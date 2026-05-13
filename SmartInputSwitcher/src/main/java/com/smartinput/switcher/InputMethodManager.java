package com.smartinput.switcher;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.editor.Editor;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;

import java.util.Locale;
import java.awt.*;
import javax.swing.*;

/**
 * 输入法管理器
 * 使用 JNA Interface 方式调用 Windows IME API，支持多种输入法
 *
 * [修复] 核心变更：
 * 1. 统一使用 ImmSetConversionStatus / ImmGetConversionStatus + IME_CMODE_NATIVE 处理所有输入法
 *    （原代码对非小狼毫/手心输入法使用 ImmSetOpenStatus，对 TSF 输入法无效）
 * 2. 新增 ImmSimulateHotKey 回退方案
 * 3. 使用 GetFocus() 替代 GetForegroundWindow() 获取正确 HWND
 * 4. 新增静默期机制，防止轮询监控覆盖自动切换结果
 * 5. JNA 加载失败时显示用户通知
 */
public class InputMethodManager {

    private static final Logger LOG = Logger.getInstance(InputMethodManager.class);

    /**
     * 输入法状态枚举
     */
    public enum InputMethodState {
        ENGLISH, CHINESE
    }

    /**
     * Windows 输入法类型
     */
    public enum WindowsInputMethod {
        AUTO_DETECT("自动检测"),
        MICROSOFT_PINYIN("微软拼音"),
        SOGOU("搜狗输入法"),
        WECHAT("微信输入法"),
        BAIDU("百度输入法"),
        XUNFEI("讯飞输入法"),
        XIAO_LANG_HAO("小狼毫"),
        SHOU_XIN("手心输入法");

        private final String displayName;

        WindowsInputMethod(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }
    }

    private static volatile InputMethodManager instance;
    private volatile InputMethodState lastKnownState = InputMethodState.ENGLISH;
    private volatile WindowsInputMethod currentInputMethod = WindowsInputMethod.AUTO_DETECT;
    private static volatile boolean jnaLoaded = false;

    // [修复] 静默期机制：自动切换后静默期内跳过轮询检测，防止监控器覆盖切换结果
    // [修复2] 从 500ms 增加到 1000ms，给 IME 更多响应时间，减少因切换延迟导致的误判
    private static final long SILENT_PERIOD_MS = 1000;
    private volatile long lastSwitchTime = 0;

    // [修复] 标记是否已通知过 JNA 加载失败，避免重复弹窗
    private static volatile boolean jnaFailureNotified = false;

    private InputMethodManager() {
        initJNA();
    }

    public static synchronized InputMethodManager getInstance() {
        if (instance == null) {
            instance = new InputMethodManager();
        }
        return instance;
    }

    private void initJNA() {
        if (!isWindows()) return;
        try {
            // [关键修复] 设置 JNA 的 ClassLoader 为插件的 ClassLoader，
            // 确保 jnidispatch.dll 能从插件依赖中正确提取和加载
            ClassLoader pluginClassLoader = InputMethodManager.class.getClassLoader();
            Thread.currentThread().setContextClassLoader(pluginClassLoader);

            // [关键修复] 强制 JNA 从 classpath 而非系统路径加载原生库
            System.setProperty("jna.nosys", "true");
            System.setProperty("jna.noclasspath", "false");

            // [修复] 使用延迟加载替代静态初始化，避免类加载时的 UnsatisfiedLinkError
            Imm32 lib = getImm32();
            if (lib != null) {
                jnaLoaded = true;
                LOG.info("JNA imm32.dll 加载成功 - Windows IME API 可用");
            } else {
                jnaLoaded = false;
                scheduleJNALoadFailureNotification();
            }
        } catch (UnsatisfiedLinkError e) {
            jnaLoaded = false;
            LOG.warn("JNA imm32.dll 加载失败: " + e.getMessage());
            scheduleJNALoadFailureNotification();
        } catch (Exception e) {
            jnaLoaded = false;
            LOG.warn("JNA imm32.dll 加载失败: " + e.getMessage());
            scheduleJNALoadFailureNotification();
        }
    }

    // ==================== 延迟加载 JNA 实例（替代静态初始化）====================

    private static volatile Imm32 imm32Instance;
    private static volatile User32Ext user32ExtInstance;
    private static volatile Kernel32Ext kernel32ExtInstance;

    private Imm32 getImm32() {
        if (imm32Instance == null) {
            synchronized (InputMethodManager.class) {
                if (imm32Instance == null) {
                    imm32Instance = Native.load("imm32", Imm32.class);
                }
            }
        }
        return imm32Instance;
    }

    private User32Ext getUser32Ext() {
        if (user32ExtInstance == null) {
            synchronized (InputMethodManager.class) {
                if (user32ExtInstance == null) {
                    user32ExtInstance = Native.load("user32", User32Ext.class);
                }
            }
        }
        return user32ExtInstance;
    }

    private Kernel32Ext getKernel32Ext() {
        if (kernel32ExtInstance == null) {
            synchronized (InputMethodManager.class) {
                if (kernel32ExtInstance == null) {
                    kernel32ExtInstance = Native.load("kernel32", Kernel32Ext.class);
                }
            }
        }
        return kernel32ExtInstance;
    }

    /**
     * [修复] 延迟显示 JNA 加载失败通知
     */
    private void scheduleJNALoadFailureNotification() {
        if (jnaFailureNotified) return;
        jnaFailureNotified = true;
        // 使用 Swing Timer 延迟 3 秒通知，确保 IDE 界面已就绪
        try {
            javax.swing.Timer timer = new javax.swing.Timer(3000, e -> {
                showJNALoadFailureNotification();
            });
            timer.setRepeats(false); // 只触发一次，自动停止
            timer.start();
        } catch (Exception ignored) {}
    }

    /**
     * [修复] 显示 JNA 加载失败的用户通知
     */
    private void showJNALoadFailureNotification() {
        try {
            com.intellij.notification.NotificationGroup notificationGroup =
                    com.intellij.notification.NotificationGroupManager.getInstance()
                            .getNotificationGroup("Smart.Input.Switcher.Notifications");
            notificationGroup.createNotification(
                    "JNA 库加载失败！自动切换功能不可用。\n请确认系统已安装 Visual C++ Redistributable，或重启 IDE 重试。",
                    com.intellij.notification.NotificationType.ERROR
            ).notify(null);
        } catch (Exception ex) {
            LOG.error("显示 JNA 加载失败通知异常: " + ex.getMessage());
        }
    }

    // ==================== JNA Interface for imm32.dll ====================

    // [修复] 移除静态 INSTANCE 初始化，改用延迟加载（见 getImm32()/getUser32Ext()/getKernel32Ext()）
    public interface Imm32 extends Library {
        Pointer ImmGetContext(WinDef.HWND hwnd);
        boolean ImmReleaseContext(WinDef.HWND hwnd, Pointer himc);
        boolean ImmGetOpenStatus(Pointer himc);
        boolean ImmSetOpenStatus(Pointer himc, boolean open);
        boolean ImmGetConversionStatus(Pointer himc, int[] conversion, int[] sentence);
        boolean ImmSetConversionStatus(Pointer himc, int conversion, int sentence);

        // [修复] 新增：模拟 IME 热键（用于回退方案）
        boolean ImmSimulateHotKey(WinDef.HWND hwnd, int hotkey);
    }

    public interface User32Ext extends Library {
        WinDef.HWND GetFocus();
        boolean AttachThreadInput(int idAttach, int idAttachTo, boolean fAttach);
        int GetWindowThreadProcessId(WinDef.HWND hWnd, int[] lpdwProcessId);
        // [修复] 新增：模拟键盘事件（用于搜狗等 TSF 输入法的 Shift 切换）
        void keybd_event(byte bVk, byte bScan, int dwFlags, int dwExtraInfo);
        // [修复] 新增：获取键盘状态（用于检测修饰键是否被按下）
        boolean GetKeyboardState(byte[] lpKeyState);
        // [修复] 新增：发送窗口消息（用于安全切换输入法，不产生全局键盘事件）
        int SendMessage(WinDef.HWND hWnd, int Msg, WinDef.WPARAM wParam, WinDef.LPARAM lParam);
    }

    public interface Kernel32Ext extends Library {
        int GetCurrentThreadId();
    }

    // IME conversion mode 常量
    private static final int IME_CMODE_NATIVE = 0x0001;

    // [修复] IME 热键常量
    private static final int IME_CHOTKEY_IME_NONIME_TOGGLE = 0x10;

    // [修复] 虚拟键码和键盘事件标志（用于 keybd_event 模拟 Shift 切换）
    private static final byte VK_SHIFT = 0x10;
    private static final int KEYEVENTF_KEYUP = 0x0002;

    // [修复] 虚拟键码常量（用于检测修饰键状态）
    private static final byte VK_CONTROL = 0x11;
    private static final byte VK_MENU = 0x12; // Alt key

    // [修复] 窗口消息常量（用于 SendMessage 方式切换输入法，不产生全局键盘事件）
    private static final int WM_INPUTLANGCHANGEREQUEST = 0x0050;
    private static final int INPUTLANGCHANGE_FORWARD = 0x0002;

    // ==================== 公共方法 ====================

    public InputMethodState getCurrentState() {
        if (isWindows() && jnaLoaded) {
            return detectWindowsIMEState();
        }
        return detectFallbackState();
    }

    public void setInputMethodState(InputMethodState targetState) {
        LOG.info("切换输入法到: " + targetState);
        try {
            if (isWindows() && jnaLoaded) {
                setWindowsIMEState(targetState == InputMethodState.CHINESE);
            }
            lastKnownState = targetState;
        } catch (Exception e) {
            LOG.error("切换输入法失败: " + e.getMessage(), e);
        }

        // [修复] 记录切换时间戳，启动静默期
        this.lastSwitchTime = System.currentTimeMillis();
    }

    public void toggleInputMethod() {
        InputMethodState current = getCurrentState();
        setInputMethodState(current == InputMethodState.ENGLISH ? InputMethodState.CHINESE : InputMethodState.ENGLISH);
    }

    public boolean isChineseInputMethod() {
        return getCurrentState() == InputMethodState.CHINESE;
    }

    public void setWindowsInputMethod(WindowsInputMethod method) {
        this.currentInputMethod = method;
    }

    public WindowsInputMethod getWindowsInputMethod() {
        return currentInputMethod;
    }

    public static boolean isJNAAvailable() {
        return jnaLoaded;
    }

    // [修复] 判断是否处于静默期内
    public boolean isInSilentPeriod() {
        if (lastSwitchTime <= 0) return false;
        return (System.currentTimeMillis() - lastSwitchTime) < SILENT_PERIOD_MS;
    }

    // ==================== Windows IME 检测与切换 ====================

    /**
     * [修复] 统一使用 ImmGetConversionStatus 检测输入法状态
     * 原代码对小狼毫/手心用 ConversionStatus，其他用 OpenStatus
     * 但 OpenStatus 对 TSF 输入法（微软拼音、搜狗、微信等）不准确
     */
    private InputMethodState detectWindowsIMEState() {
        try {
            WinDef.HWND hwnd = getTargetHwnd();
            if (hwnd == null) return lastKnownState;

            Pointer himc = getImm32().ImmGetContext(hwnd);
            if (himc == null) {
                LOG.debug("无法获取 IME 上下文");
                return lastKnownState;
            }

            try {
                // [修复] 所有输入法统一使用 ImmGetConversionStatus 检测
                int[] conversion = new int[1];
                int[] sentence = new int[1];
                if (getImm32().ImmGetConversionStatus(himc, conversion, sentence)) {
                    // IME_CMODE_NATIVE (0x0001) 表示中文模式
                    boolean nativeMode = (conversion[0] & IME_CMODE_NATIVE) != 0;
                    InputMethodState state = nativeMode ? InputMethodState.CHINESE : InputMethodState.ENGLISH;
                    lastKnownState = state;
                    return state;
                } else {
                    LOG.debug("ImmGetConversionStatus 调用返回 false");
                }

                // [修复] 回退方案：不再使用 ImmGetOpenStatus（对 TSF 输入法不准确）
                // ImmGetOpenStatus 只表示 IME 是否"打开"，不代表中英文模式
                // 直接返回上次已知状态
                LOG.debug("ImmGetConversionStatus 失败，回退到 lastKnownState: " + lastKnownState);
                return lastKnownState;
            } finally {
                getImm32().ImmReleaseContext(hwnd, himc);
            }
        } catch (UnsatisfiedLinkError e) {
            LOG.warn("JNA native 方法调用失败: " + e.getMessage());
            jnaLoaded = false;
        } catch (Exception e) {
            LOG.warn("Windows IME 检测异常: " + e.getMessage());
        }
        return lastKnownState;
    }

    /**
     * [修复] 统一使用 ImmSetConversionStatus 切换输入法状态
     * 并添加多级回退策略保证可靠性
     */
    private void setWindowsIMEState(boolean open) {
        try {
            WinDef.HWND hwnd = getTargetHwnd();
            if (hwnd == null) {
                LOG.warn("无法获取目标窗口句柄，跳过 IME 切换");
                return;
            }

            Pointer himc = getImm32().ImmGetContext(hwnd);
            if (himc == null) {
                LOG.warn("无法获取 IME 上下文，尝试热键回退方案");
                // [修复] 无法获取上下文时尝试热键方式
                tryHotKeyFallback(hwnd, open);
                return;
            }

            try {
                // [修复] ===== 方案一：ImmSetConversionStatus（主方案，适用于所有现代输入法）=====
                int[] conversion = new int[1];
                int[] sentence = new int[1];
                if (getImm32().ImmGetConversionStatus(himc, conversion, sentence)) {
                    if (open) {
                        conversion[0] |= IME_CMODE_NATIVE;  // 设置中文模式
                    } else {
                        conversion[0] &= ~IME_CMODE_NATIVE; // 清除中文模式 → 英文模式
                    }
                    boolean success = getImm32().ImmSetConversionStatus(himc, conversion[0], sentence[0]);

                    if (success) {
                        // [修复] 信任 API 返回值，不再立即验证（TSF 输入法状态更新非即时）
                        LOG.info("ImmSetConversionStatus 切换成功: " + (open ? "中文" : "英文"));
                        lastKnownState = open ? InputMethodState.CHINESE : InputMethodState.ENGLISH;
                        return;
                    } else {
                        LOG.warn("ImmSetConversionStatus 返回 false，尝试回退方案");
                    }
                } else {
                    LOG.warn("ImmGetConversionStatus 返回 false，尝试回退方案");
                }

                // [修复] ===== 方案二：ImmSimulateHotKey（热键模拟）=====
                LOG.info("尝试 ImmSimulateHotKey 回退方案");
                if (tryHotKeyFallback(hwnd, open)) {
                    lastKnownState = open ? InputMethodState.CHINESE : InputMethodState.ENGLISH;
                    return;
                }

                // [修复] ===== 方案三：SendMessage + WM_INPUTLANGCHANGEREQUEST（安全，不产生全局键盘事件）=====
                // 替代原来的 keybd_event(VK_SHIFT) 方案
                // 原因：keybd_event 模拟的 Shift 是系统级全局键盘事件
                // 当用户正按着 Ctrl/Shift 触发插件快捷键时，模拟的 Shift 会组合成 Ctrl+Shift
                // 触发 IDE 的快捷键（如 Ctrl+Shift+F "在文件中查找"）
                LOG.info("尝试 SendMessage 切换输入法方案");
                if (trySendMessageFallback(hwnd, open)) {
                    lastKnownState = open ? InputMethodState.CHINESE : InputMethodState.ENGLISH;
                    return;
                }

                // [修复] ===== 方案四：keybd_event Shift（最后手段，有修饰键安全检查）=====
                LOG.info("尝试 keybd_event Shift 回退方案（有安全检查）");
                if (tryKeybdEventFallback(open)) {
                    lastKnownState = open ? InputMethodState.CHINESE : InputMethodState.ENGLISH;
                    return;
                }

                // [修复] 移除 ImmSetOpenStatus 兜底方案
                // 原因：当 open=false 时，ImmSetOpenStatus 会彻底关闭 IME（而非切换到英文模式）
                // 导致用户无法再使用输入法，必须手动重新打开
                LOG.warn("所有切换方案均未成功");

            } finally {
                getImm32().ImmReleaseContext(hwnd, himc);
            }
        } catch (UnsatisfiedLinkError e) {
            LOG.warn("JNA native 方法调用失败: " + e.getMessage());
            jnaLoaded = false;
        } catch (Exception e) {
            LOG.warn("Windows IME 切换异常: " + e.getMessage(), e);
        }
    }

    /**
     * [修复] 验证切换结果是否生效
     */
    private boolean verifySwitchResult(Pointer himc, boolean expectChinese) {
        try {
            int[] conversion = new int[1];
            int[] sentence = new int[1];
            if (getImm32().ImmGetConversionStatus(himc, conversion, sentence)) {
                boolean isNative = (conversion[0] & IME_CMODE_NATIVE) != 0;
                return isNative == expectChinese;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /**
     * [修复] 使用 ImmSimulateHotKey 热键方式切换
     */
    private boolean tryHotKeyFallback(WinDef.HWND hwnd, boolean wantChinese) {
        try {
            // 先检测当前状态
            Pointer himc = getImm32().ImmGetContext(hwnd);
            if (himc == null) return false;
            try {
                int[] conversion = new int[1];
                int[] sentence = new int[1];
                if (!getImm32().ImmGetConversionStatus(himc, conversion, sentence)) {
                    return false;
                }
                boolean currentlyChinese = (conversion[0] & IME_CMODE_NATIVE) != 0;

                // 只有当前状态与目标不一致时才需要切换
                if (currentlyChinese != wantChinese) {
                    boolean result = getImm32().ImmSimulateHotKey(hwnd, IME_CHOTKEY_IME_NONIME_TOGGLE);
                    LOG.info("ImmSimulateHotKey 结果: " + result + " (目标: " + (wantChinese ? "中文" : "英文") + ")");
                    return result;
                } else {
                    LOG.info("当前已是目标状态，无需热键切换");
                    return true;
                }
            } finally {
                getImm32().ImmReleaseContext(hwnd, himc);
            }
        } catch (Exception e) {
            LOG.warn("ImmSimulateHotKey 回退方案异常: " + e.getMessage());
        }
        return false;
    }

    /**
     * [修复] 方案三（安全替代）：使用 SendMessage + WM_INPUTLANGCHANGEREQUEST 切换输入法
     *
     * 替代原来的 keybd_event(VK_SHIFT) 方案，原因：
     * keybd_event 模拟的 Shift 按键是系统级全局事件，
     * 当用户正按着 Ctrl/Shift 触发插件动作时，模拟的 Shift 会组合成 Ctrl+Shift，
     * 触发 IDE 的快捷键（如 Ctrl+Shift+F "在文件中查找"）。
     *
     * SendMessage 只向目标窗口发送消息，不会产生真实的键盘事件，
     * 因此不会触发任何快捷键。
     */
    private boolean trySendMessageFallback(WinDef.HWND hwnd, boolean wantChinese) {
        try {
            // 先检测当前状态，避免不必要的切换
            InputMethodState current = detectWindowsIMEState();
            boolean currentlyChinese = (current == InputMethodState.CHINESE);

            if (currentlyChinese == wantChinese) {
                LOG.info("当前已是目标状态，无需 SendMessage 切换");
                return true;
            }

            // 使用 WM_INPUTLANGCHANGEREQUEST 请求切换输入法语言
            int result = getUser32Ext().SendMessage(
                    hwnd,
                    WM_INPUTLANGCHANGEREQUEST,
                    new WinDef.WPARAM(INPUTLANGCHANGE_FORWARD),
                    new WinDef.LPARAM(0)
            );
            LOG.info("SendMessage WM_INPUTLANGCHANGEREQUEST 结果: " + result
                    + " (目标: " + (wantChinese ? "中文" : "英文") + ")");

            // 等待 IME 响应
            Thread.sleep(100);

            // 验证切换结果
            InputMethodState newState = detectWindowsIMEState();
            boolean success = (newState == (wantChinese ? InputMethodState.CHINESE : InputMethodState.ENGLISH));
            LOG.info("SendMessage 切换结果: " + (success ? "成功" : "未达预期")
                    + " (目标: " + (wantChinese ? "中文" : "英文")
                    + ", 实际: " + newState + ")");
            return success;
        } catch (Exception e) {
            LOG.warn("SendMessage 切换方案异常: " + e.getMessage());
            return false;
        }
    }

    /**
     * [修复] 方案四（最后手段，有安全检查）：模拟 Shift 按键切换
     *
     * 此方法仅在以下所有条件满足时才执行：
     * 1. SendMessage 方案失败
     * 2. 检测到没有 Ctrl/Alt/Shift 修饰键被按住
     * 避免模拟的 Shift 与用户正按着的 Ctrl/Alt 组合成快捷键。
     * 如果检测到修饰键被按住，直接跳过，返回 false。
     */
    private boolean tryKeybdEventFallback(boolean wantChinese) {
        try {
            // [关键安全检查] 检测当前是否有 Ctrl/Alt/Shift 等修饰键被按下
            byte[] keyState = new byte[256];
            if (getUser32Ext().GetKeyboardState(keyState)) {
                boolean ctrlHeld = (keyState[VK_CONTROL] & 0x80) != 0;
                boolean altHeld = (keyState[VK_MENU] & 0x80) != 0;
                boolean shiftHeld = (keyState[VK_SHIFT] & 0x80) != 0;

                if (ctrlHeld || altHeld || shiftHeld) {
                    LOG.warn("检测到修饰键被按住 (Ctrl=" + ctrlHeld
                            + ", Alt=" + altHeld
                            + ", Shift=" + shiftHeld
                            + ")，跳过 keybd_event 避免触发快捷键");
                    return false;
                }
            }

            // 先确认当前状态确实需要切换
            InputMethodState current = detectWindowsIMEState();
            boolean currentlyChinese = (current == InputMethodState.CHINESE);

            if (currentlyChinese == wantChinese) {
                LOG.info("当前已是目标状态，无需 Shift 切换");
                return true;
            }

            // 模拟 Shift 按下和释放
            LOG.info("尝试 keybd_event 模拟 Shift 切换 (目标: " + (wantChinese ? "中文" : "英文") + ")");
            getUser32Ext().keybd_event(VK_SHIFT, (byte) 0, 0, 0);                        // Shift down
            Thread.sleep(30);  // 短暂延迟确保 IME 能接收到
            getUser32Ext().keybd_event(VK_SHIFT, (byte) 0, KEYEVENTF_KEYUP, 0);          // Shift up

            // 等待 IME 响应
            Thread.sleep(100);

            // 验证切换结果
            InputMethodState newState = detectWindowsIMEState();
            boolean success = (newState == (wantChinese ? InputMethodState.CHINESE : InputMethodState.ENGLISH));
            LOG.info("keybd_event Shift 切换结果: " + (success ? "成功" : "失败")
                     + " (目标: " + (wantChinese ? "中文" : "英文")
                     + ", 实际: " + newState + ")");
            return success;
        } catch (Exception e) {
            LOG.warn("keybd_event Shift 切换异常: " + e.getMessage());
            return false;
        }
    }

    /**
     * [修复] 获取目标窗口句柄
     * 策略优先级：
     * 1. 通过当前编辑器的 AWT 组件获取真实 HWND（最可靠）
     * 2. 使用 AttachThreadInput + GetFocus() 获取拥有键盘焦点的控件句柄（解决跨线程问题）
     * 3. 回退到 GetForegroundWindow() 获取前台窗口
     */
    private WinDef.HWND getTargetHwnd() {
        try {
            // ===== 方案一：通过编辑器组件获取原生 HWND =====
            Editor editor = getCurrentEditor();
            if (editor != null && !editor.isDisposed()) {
                JComponent component = editor.getContentComponent();
                if (component != null && component.isDisplayable()) {
                    long hwnd = getNativeWindowHandle(component);
                    if (hwnd != 0L) {
                        LOG.debug("getTargetHwnd: 通过编辑器组件获取 HWND 成功");
                        return new WinDef.HWND(new Pointer(hwnd));
                    }
                }
            }

            // ===== 方案二：AttachThreadInput + GetFocus() =====
            // [核心修复] Windows API GetFocus() 只返回调用线程消息队列中拥有焦点的控件
            // JVM 插件代码运行在非 UI 线程上，直接调用 GetFocus() 总是返回 null
            // 解决方案：使用 AttachThreadInput 将当前线程附加到前台窗口的线程
            WinDef.HWND fgWnd = User32.INSTANCE.GetForegroundWindow();
            if (fgWnd != null) {
                int foregroundThreadId = getUser32Ext().GetWindowThreadProcessId(fgWnd, null);
                int currentThreadId = getKernel32Ext().GetCurrentThreadId();

                // 只有在不同线程时才需要 attach
                if (foregroundThreadId != currentThreadId) {
                    boolean attached = getUser32Ext().AttachThreadInput(currentThreadId, foregroundThreadId, true);
                    try {
                        WinDef.HWND focusHwnd = getUser32Ext().GetFocus();
                        if (focusHwnd != null && Pointer.nativeValue(focusHwnd.getPointer()) != 0L) {
                            LOG.debug("getTargetHwnd: 通过 AttachThreadInput+GetFocus 获取 HWND");
                            return focusHwnd;
                        }
                    } finally {
                        // 务必 detach，否则会影响前台线程的消息处理
                        if (attached) {
                            getUser32Ext().AttachThreadInput(currentThreadId, foregroundThreadId, false);
                        }
                    }
                } else {
                    // 同一线程，直接调用 GetFocus
                    WinDef.HWND focusHwnd = getUser32Ext().GetFocus();
                    if (focusHwnd != null && Pointer.nativeValue(focusHwnd.getPointer()) != 0L) {
                        LOG.debug("getTargetHwnd: 通过 GetFocus 获取 HWND");
                        return focusHwnd;
                    }
                }
            }

            // ===== 方案三：GetForegroundWindow() — 前台顶级窗口（最终回退）=====
            if (fgWnd != null) {
                LOG.debug("getTargetHwnd: 通过 GetForegroundWindow 获取 HWND");
                return fgWnd;
            }

            LOG.debug("getTargetHwnd: 所有方案均返回 null");
            return null;
        } catch (UnsatisfiedLinkError e) {
            LOG.warn("User32Ext/Kernel32Ext 调用失败，回退到 GetForegroundWindow: " + e.getMessage());
            return getForegroundWindowFallback();
        } catch (Exception e) {
            LOG.warn("获取目标窗口句柄失败: " + e.getMessage(), e);
            return getForegroundWindowFallback();
        }
    }

    /**
     * [新增] 通过 AWT/Swing 组件获取 Windows 原生窗口句柄
     * 比直接调用 GetFocus() 更可靠，因为 Java AWT 组件有确定的 peer 关系
     */
    private long getNativeWindowHandle(Component component) {
        try {
            Window window = SwingUtilities.getWindowAncestor(component);
            if (window == null) return 0L;

            // 方法1: 尝试 Component.getPeer().getHWnd()（JDK 8）
            try {
                java.lang.reflect.Field peerField = java.awt.Component.class.getDeclaredField("peer");
                peerField.setAccessible(true);
                Object peer = peerField.get(window);
                if (peer != null) {
                    java.lang.reflect.Method getHwndMethod = peer.getClass().getMethod("getHWnd");
                    Object result = getHwndMethod.invoke(peer);
                    if (result instanceof Long) {
                        long hwnd = (Long) result;
                        if (hwnd != 0L) return hwnd;
                    }
                }
            } catch (Exception ignored) {}

            // 方法2: 尝试 sun.awt.windows.WComponentPeer 直接获取
            try {
                java.lang.reflect.Method getHwnd = window.getClass().getMethod("getHWnd");
                Object result = getHwnd.invoke(window);
                if (result instanceof Long) {
                    return (Long) result;
                }
            } catch (Exception ignored) {}

        } catch (Exception e) {
            LOG.debug("通过 AWT 组件获取 HWND 失败: " + e.getMessage());
        }
        return 0L;
    }

    /**
     * [新增] 获取当前活动的编辑器实例
     */
    private Editor getCurrentEditor() {
        try {
            // 通过 ProjectManager 获取所有已打开的项目
            com.intellij.openapi.project.Project[] projects =
                    com.intellij.openapi.project.ProjectManager.getInstance().getOpenProjects();
            for (com.intellij.openapi.project.Project project : projects) {
                com.intellij.openapi.fileEditor.FileEditorManager manager =
                        com.intellij.openapi.fileEditor.FileEditorManager.getInstance(project);
                Editor editor = manager.getSelectedTextEditor();
                if (editor != null && !editor.isDisposed()) {
                    return editor;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    /**
     * 原始的 GetForegroundWindow 方法作为最终回退
     */
    private WinDef.HWND getForegroundWindowFallback() {
        try {
            return User32.INSTANCE.GetForegroundWindow();
        } catch (Exception e) {
            LOG.warn("获取前台窗口句柄失败: " + e.getMessage());
            return null;
        }
    }

    private InputMethodState detectFallbackState() {
        try {
            Locale locale = Locale.getDefault();
            if (locale != null && "zh".equals(locale.getLanguage())) {
                return InputMethodState.CHINESE;
            }
        } catch (Exception ignored) {}
        return lastKnownState;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }
}
