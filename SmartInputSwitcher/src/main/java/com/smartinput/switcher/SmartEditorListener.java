package com.smartinput.switcher;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.event.*;
import com.intellij.openapi.project.Project;
import com.intellij.util.Alarm;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 编辑器监听器
 * 负责监听编辑器中的光标移动和按键事件，自动切换输入法
 *
 * [修复] 核心变更：
 * - 自动切换后同步状态到 stateMonitor 并触发静默期（由 InputMethodManager 内部管理）
 * - focusGained / focusLost 切换后同样同步状态
 *
 * [修复2] 自动切换验证 + 重试 + 冷却机制：
 * - 自动切换后 300ms 验证结果，失败则重试一次
 * - 重试仍失败则进入冷却期（5秒），期间不再自动切换
 * - 防止自动切换失败时与轮询监控产生循环冲突，导致"手动切换"误报
 */
public class SmartEditorListener implements CaretListener, KeyListener, FocusListener {

    private static final Logger LOG = Logger.getInstance(SmartEditorListener.class);

    private static final long DEBOUNCE_DELAY_MS = 50;

    /** [修复2] 自动切换失败后的冷却期（毫秒） */
    private static final long AUTO_SWITCH_COOLDOWN_MS = 5000;

    private final Project project;
    private final InputMethodManager inputMethodManager;
    private final Settings settings;
    private final Alarm debounceAlarm;

    /** [修复2] 自动切换验证定时器 */
    private final Alarm verificationAlarm;

    private volatile Editor currentEditor;
    private volatile int lastProcessedOffset = -1;
    private final AtomicBoolean isProcessing = new AtomicBoolean(false);
    private final AtomicBoolean isAutoSwitchEnabled = new AtomicBoolean(true);

    /** [修复2] 上次自动切换失败的时间戳，用于冷却期判断 */
    private volatile long lastFailedAutoSwitchTime = 0;

    // 光标装饰器
    private final Map<Editor, InputMethodIndicator> indicatorMap = new ConcurrentHashMap<>();

    // 光标颜色处理器
    private final Map<Editor, CursorColorHandler> cursorColorMap = new ConcurrentHashMap<>();

    // 符号替换器
    private final Map<Editor, SymbolReplacer> symbolReplacerMap = new ConcurrentHashMap<>();

    // 输入法状态监控器
    private final InputMethodStateMonitor stateMonitor;

    // 是否正在组合输入
    private volatile boolean isComposing = false;

    // 上次切换原因
    private volatile String lastSwitchReason = "";

    public SmartEditorListener(@NotNull Project project) {
        this.project = project;
        this.inputMethodManager = InputMethodManager.getInstance();
        this.settings = Settings.getInstance();
        this.debounceAlarm = new Alarm(Alarm.ThreadToUse.SWING_THREAD);
        this.verificationAlarm = new Alarm(Alarm.ThreadToUse.SWING_THREAD);
        this.stateMonitor = new InputMethodStateMonitor(project);
    }

    /**
     * 关联编辑器
     */
    public void attachToEditor(@NotNull Editor editor) {
        try {
            // [修复] 不再无条件覆盖 currentEditor，仅在没有当前编辑器时设置
            if (this.currentEditor == null || this.currentEditor.isDisposed()) {
                this.currentEditor = editor;
            }

            try {
                editor.getCaretModel().addCaretListener(this);
            } catch (Exception e) {
                LOG.warn("添加 CaretListener 失败: " + e.getMessage());
            }

            try {
                editor.getContentComponent().addKeyListener(this);
            } catch (Exception e) {
                LOG.warn("添加 KeyListener 失败: " + e.getMessage());
            }

            try {
                editor.getContentComponent().addFocusListener(this);
            } catch (Exception e) {
                LOG.warn("添加 FocusListener 失败: " + e.getMessage());
            }

            // 创建光标装饰器
            indicatorMap.computeIfAbsent(editor, k -> {
                try {
                    return new InputMethodIndicator(editor);
                } catch (Exception e) {
                    LOG.warn("创建 InputMethodIndicator 失败: " + e.getMessage());
                    return null;
                }
            });

            // 创建光标颜色处理器
            cursorColorMap.computeIfAbsent(editor, k -> {
                try {
                    return new CursorColorHandler(editor);
                } catch (Exception e) {
                    LOG.warn("创建 CursorColorHandler 失败: " + e.getMessage());
                    return null;
                }
            });

            // 创建符号替换器
            symbolReplacerMap.computeIfAbsent(editor, k -> {
                try {
                    SymbolReplacer replacer = new SymbolReplacer(project, editor);
                    editor.getDocument().addDocumentListener(replacer);
                    return replacer;
                } catch (Exception e) {
                    LOG.warn("创建 SymbolReplacer 失败: " + e.getMessage());
                    return null;
                }
            });

            // 注册输入法状态监控回调
            stateMonitor.addListener(editor, (isChinese, reason) -> {
                SwingUtilities.invokeLater(() -> {
                    updateIndicator(editor, isChinese, reason);
                    updateCursorColor(editor, isChinese);
                    // [修复2] 根据原因判断是否为自动切换
                    boolean isAutoSwitch = "自动切换".equals(reason) || "冷却中".equals(reason);
                    updateStatusBar(isChinese, reason, isAutoSwitch);
                });
            });

            // 初始状态更新
            try {
                boolean isChinese = inputMethodManager.isChineseInputMethod();
                InputMethodIndicator indicator = indicatorMap.get(editor);
                if (indicator != null) {
                    indicator.update(isChinese, "初始化");
                }
                updateCursorColor(editor, isChinese);
                stateMonitor.setKnownState(isChinese);
            } catch (Exception e) {
                LOG.warn("初始状态更新失败: " + e.getMessage());
            }

            // 启动状态监控
            stateMonitor.start();

        } catch (Exception e) {
            LOG.error("attachToEditor 异常: " + e.getMessage(), e);
        }
    }

    /**
     * 解除关联
     */
    public void detachFromEditor(@NotNull Editor editor) {
        try {
            try {
                editor.getCaretModel().removeCaretListener(this);
            } catch (Exception ignored) {}

            try {
                editor.getContentComponent().removeKeyListener(this);
            } catch (Exception ignored) {}

            try {
                editor.getContentComponent().removeFocusListener(this);
            } catch (Exception ignored) {}

            // 移除状态监控回调
            stateMonitor.removeListener(editor);

            // 释放光标装饰器
            InputMethodIndicator indicator = indicatorMap.remove(editor);
            if (indicator != null) {
                indicator.dispose();
            }

            // 释放光标颜色处理器
            CursorColorHandler colorHandler = cursorColorMap.remove(editor);
            if (colorHandler != null) {
                colorHandler.dispose();
            }

            // 释放符号替换器
            SymbolReplacer replacer = symbolReplacerMap.remove(editor);
            if (replacer != null) {
                replacer.dispose();
            }

            if (currentEditor == editor) {
                currentEditor = null;
            }
        } catch (Exception e) {
            LOG.warn("detachFromEditor 异常: " + e.getMessage());
        }
    }

    @Override
    public void caretPositionChanged(@NotNull CaretEvent e) {
        try {
            if (!settings.isEnabled() || !isAutoSwitchEnabled.get()) {
                return;
            }

            // [修复] 光标移动时重置组合输入状态
            // 原因：用户移动光标说明已完成当前输入，不应再阻塞自动切换
            // 原 isComposing 只在 Space/Enter/TAB 时重置，其他操作后永远卡住
            isComposing = false;

            Editor editor = e.getEditor();
            int offset = editor.getCaretModel().getOffset();

            if (offset == lastProcessedOffset) return;

            debounceAlarm.cancelAllRequests();
            debounceAlarm.addRequest(() -> processCaretChange(editor, offset), DEBOUNCE_DELAY_MS);
        } catch (Exception ex) {
            LOG.warn("caretPositionChanged 异常: " + ex.getMessage());
        }
    }

    /**
     * 处理光标位置变化
     * [修复] setInputMethodState 内部会自动设置静默期时间戳，
     * 调用后再同步 stateMonitor 即可防止轮询冲突
     *
     * [修复2] 移除不必要的 SwingUtilities.invokeLater 二次投递：
     * debounceAlarm 已在 SWING_THREAD 上执行，无需再投递。
     * 原来的二次投递导致 isProcessing 锁定期延长到下一个事件循环，
     * 期间所有光标变化被丢弃。
     *
     * [修复3] isProcessing 标志在所有退出路径上都必须重置为 false，
     * 否则一旦 isChineseInputMethod() 抛异常，自动切换将永久失效。
     *
     * [修复4] 自动切换冷却机制：如果最近自动切换失败，在冷却期内不再尝试自动切换，
     * 避免与轮询监控产生循环冲突导致"手动切换"误报。
     */
    private void processCaretChange(@NotNull Editor editor, int offset) {
        if (isProcessing.getAndSet(true)) return;

        lastProcessedOffset = offset;

        try {
            final boolean targetChinese;
            final String reason;

            // 使用 ContextAnalyzer 分析上下文
            ContextAnalyzer.AnalysisResult result = ContextAnalyzer.analyze(editor, settings);
            targetChinese = result.shouldUseChinese();
            reason = result.getReason();

            // 检测当前输入法状态
            boolean currentIsChinese;
            try {
                currentIsChinese = inputMethodManager.isChineseInputMethod();
            } catch (Exception e) {
                LOG.warn("检测输入法状态失败: " + e.getMessage());
                isProcessing.set(false); // [修复] 必须重置，否则自动切换永久失效
                return;
            }

            try {
                // 如果状态不匹配，切换
                if (targetChinese != currentIsChinese) {
                    // [修复4] 检查是否在自动切换冷却期内
                    long timeSinceFailedSwitch = System.currentTimeMillis() - lastFailedAutoSwitchTime;
                    if (lastFailedAutoSwitchTime > 0 && timeSinceFailedSwitch < AUTO_SWITCH_COOLDOWN_MS) {
                        // 冷却期内，不尝试自动切换，只更新 UI 显示实际状态
                        LOG.debug("自动切换冷却期内，跳过切换 (剩余: " + (AUTO_SWITCH_COOLDOWN_MS - timeSinceFailedSwitch) + "ms)");
                        updateIndicator(editor, currentIsChinese, "冷却中");
                        updateCursorColor(editor, currentIsChinese);
                        updateStatusBar(currentIsChinese, "冷却中", true);
                        stateMonitor.setKnownState(currentIsChinese);
                    } else {
                        LOG.info("自动切换输入法: " + (targetChinese ? "中文" : "英文") + " 原因: " + reason);

                        inputMethodManager.setInputMethodState(
                                targetChinese
                                        ? InputMethodManager.InputMethodState.CHINESE
                                        : InputMethodManager.InputMethodState.ENGLISH
                        );
                        lastSwitchReason = reason;

                        stateMonitor.setKnownState(targetChinese);

                        updateIndicator(editor, targetChinese, reason);
                        updateCursorColor(editor, targetChinese);
                        updateStatusBar(targetChinese, reason, true);

                        // [修复4] 调度自动切换验证
                        scheduleAutoSwitchVerification(editor, targetChinese, reason);
                    }
                } else {
                    // 状态匹配，清除冷却标记
                    if (lastFailedAutoSwitchTime > 0 && currentIsChinese == targetChinese) {
                        lastFailedAutoSwitchTime = 0;
                    }
                    updateIndicator(editor, currentIsChinese, reason);
                    updateCursorColor(editor, currentIsChinese);
                    updateStatusBar(currentIsChinese, reason, true);
                }
            } catch (Exception ex) {
                LOG.warn("切换输入法失败: " + ex.getMessage());
            }
        } catch (Exception e) {
            LOG.warn("processCaretChange 异常: " + e.getMessage());
        } finally {
            isProcessing.set(false); // [修复] 统一在 finally 中重置，确保所有路径都不遗漏
        }
    }

    /**
     * [修复4] 调度自动切换验证任务
     * 在自动切换后延迟验证结果，如果切换未生效则重试一次
     * 重试仍失败则进入冷却期，防止循环冲突
     */
    private void scheduleAutoSwitchVerification(@NotNull Editor editor, boolean targetChinese, String reason) {
        verificationAlarm.cancelAllRequests();
        verificationAlarm.addRequest(() -> {
            try {
                boolean actualIsChinese = inputMethodManager.isChineseInputMethod();
                if (actualIsChinese == targetChinese) {
                    // 切换成功
                    LOG.info("自动切换验证通过: " + (targetChinese ? "中文" : "英文"));
                    stateMonitor.setKnownState(targetChinese);
                    return;
                }

                // 切换未生效，重试一次
                LOG.warn("自动切换未生效 (目标: " + (targetChinese ? "中文" : "英文")
                        + ", 实际: " + (actualIsChinese ? "中文" : "英文") + ")，尝试重试...");

                inputMethodManager.setInputMethodState(
                        targetChinese
                                ? InputMethodManager.InputMethodState.CHINESE
                                : InputMethodManager.InputMethodState.ENGLISH
                );

                // 延迟验证重试结果
                verificationAlarm.cancelAllRequests();
                verificationAlarm.addRequest(() -> {
                    try {
                        boolean retryResult = inputMethodManager.isChineseInputMethod();
                        if (retryResult == targetChinese) {
                            // 重试成功
                            LOG.info("自动切换重试成功: " + (targetChinese ? "中文" : "英文"));
                            stateMonitor.setKnownState(targetChinese);
                        } else {
                            // 重试也失败，进入冷却期
                            LOG.warn("自动切换重试仍未生效 (目标: " + (targetChinese ? "中文" : "英文")
                                    + ", 实际: " + (retryResult ? "中文" : "英文") + ")，进入冷却期 " + AUTO_SWITCH_COOLDOWN_MS + "ms");
                            lastFailedAutoSwitchTime = System.currentTimeMillis();
                            stateMonitor.setKnownState(retryResult);
                            updateIndicator(editor, retryResult, "自动切换");
                            updateCursorColor(editor, retryResult);
                            updateStatusBar(retryResult, "自动切换", true);
                        }
                    } catch (Exception ex) {
                        LOG.warn("二次验证异常: " + ex.getMessage());
                        lastFailedAutoSwitchTime = System.currentTimeMillis();
                    }
                }, 300);

            } catch (Exception ex) {
                LOG.warn("自动切换验证异常: " + ex.getMessage());
                lastFailedAutoSwitchTime = System.currentTimeMillis();
            }
        }, 300);
    }

    /**
     * 更新光标装饰器
     */
    private void updateIndicator(@NotNull Editor editor, boolean isChinese, String reason) {
        try {
            InputMethodIndicator indicator = indicatorMap.get(editor);
            if (indicator != null) {
                indicator.update(isChinese, reason);
            }
        } catch (Exception e) {
            LOG.warn("更新光标装饰器失败: " + e.getMessage());
        }
    }

    /**
     * 更新光标颜色
     */
    private void updateCursorColor(@NotNull Editor editor, boolean isChinese) {
        try {
            CursorColorHandler handler = cursorColorMap.get(editor);
            if (handler != null) {
                handler.update(isChinese);
            }
        } catch (Exception e) {
            LOG.warn("更新光标颜色失败: " + e.getMessage());
        }
    }

    /**
     * 更新状态栏
     */
    private void updateStatusBar(boolean isChinese, String reason, boolean isAutoSwitch) {
        try {
            com.intellij.openapi.wm.WindowManager wm = com.intellij.openapi.wm.WindowManager.getInstance();
            com.intellij.openapi.wm.IdeFrame frame = wm.getIdeFrame(project);
            if (frame != null && frame.getStatusBar() != null) {
                com.intellij.openapi.wm.StatusBarWidget widget =
                        frame.getStatusBar().getWidget(SmartInputStatusBarWidget.ID);
                if (widget instanceof SmartInputStatusBarWidget) {
                    ((SmartInputStatusBarWidget) widget).updateState(isChinese, reason, isAutoSwitch);
                }
            }
        } catch (Exception e) {
            // 静默处理
        }
    }

    @Override
    public void keyTyped(KeyEvent e) {
        try {
            if (!settings.isEnabled()) return;

            char c = e.getKeyChar();
            if (Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                    || Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                    || Character.UnicodeBlock.of(c) == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS) {

                isComposing = true;
                if (!inputMethodManager.isChineseInputMethod() && isAutoSwitchEnabled.get()) {
                    inputMethodManager.setInputMethodState(InputMethodManager.InputMethodState.CHINESE);
                    // [修复] keyTyped 触发切换后也同步状态
                    stateMonitor.setKnownState(true);
                }
            }
        } catch (Exception ex) {
            LOG.warn("keyTyped 异常: " + ex.getMessage());
        }
    }

    @Override
    public void keyPressed(KeyEvent e) {
        try {
            if (e.getKeyCode() == KeyEvent.VK_SPACE && isComposing) {
                isComposing = false;
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void keyReleased(KeyEvent e) {
        try {
            if (e.getKeyCode() == KeyEvent.VK_ENTER || e.getKeyCode() == KeyEvent.VK_TAB) {
                if (isComposing) isComposing = false;
            }
        } catch (Exception ignored) {}
    }

    // ==================== FocusListener 实现 ====================

    @Override
    public void focusGained(FocusEvent e) {
        // [修复] 尝试从事件源解析目标编辑器，而非直接使用 currentEditor
        // 原因：多编辑器场景下 currentEditor 可能不是获得焦点的那个编辑器
        Editor targetEditor = resolveEditorFromFocusEvent(e);
        if (targetEditor != null && !targetEditor.isDisposed()) {
            focusGained(targetEditor);
        } else if (currentEditor != null && !currentEditor.isDisposed()) {
            focusGained(currentEditor);
        }
    }

    /**
     * [修复] 从 FocusEvent 中解析目标编辑器
     */
    private Editor resolveEditorFromFocusEvent(FocusEvent e) {
        try {
            java.awt.Component component = e.getComponent();
            if (component == null) return null;

            // 遍历所有已关联的编辑器，检查哪个拥有该组件
            for (Editor editor : indicatorMap.keySet()) {
                if (editor.isDisposed()) continue;
                java.awt.Component editorComponent = editor.getContentComponent();
                if (editorComponent == component || SwingUtilities.isDescendingFrom(component, editorComponent)) {
                    return editor;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    @Override
    public void focusLost(FocusEvent e) {
        if (currentEditor != null && !currentEditor.isDisposed()) {
            focusLost(currentEditor);
        }
    }

    /**
     * 焦点获得时处理
     * [修复] 切换后同步 stateMonitor 状态
     * [修复2] FocusListener 回调本身就在 Swing 线程，移除多余的 invokeLater
     */
    public void focusGained(@NotNull Editor editor) {
        try {
            if (!settings.isEnabled()) return;

            // [修复] FocusListener 回调已在 Swing 线程，无需 invokeLater
            try {
                // 焦点获得时，根据上下文重新分析并切换
                ContextAnalyzer.AnalysisResult result = ContextAnalyzer.analyze(editor, settings);
                boolean shouldUseChinese = result.shouldUseChinese();
                String reason = result.getReason();

                boolean currentIsChinese = inputMethodManager.isChineseInputMethod();

                if (shouldUseChinese != currentIsChinese && isAutoSwitchEnabled.get()) {
                    // [修复] setInputMethodState 内部会启动静默期
                    inputMethodManager.setInputMethodState(
                            shouldUseChinese
                                    ? InputMethodManager.InputMethodState.CHINESE
                                    : InputMethodManager.InputMethodState.ENGLISH
                    );
                    // 同步状态监控器
                    stateMonitor.setKnownState(shouldUseChinese);
                }

                boolean isChinese = shouldUseChinese && isAutoSwitchEnabled.get() ? shouldUseChinese : currentIsChinese;
                updateIndicator(editor, isChinese, "焦点切换");
                updateCursorColor(editor, isChinese);
                updateStatusBar(isChinese, "焦点切换", false);
            } catch (Exception ex) {
                LOG.warn("focusGained 更新失败: " + ex.getMessage());
            }
        } catch (Exception e) {
            LOG.warn("focusGained 异常: " + e.getMessage());
        }
    }

    /**
     * 焦点丢失时处理
     * [修复] 切换后同步 stateMonitor 状态
     * [修复2] FocusListener 回调本身就在 Swing 线程，移除多余的 invokeLater
     */
    public void focusLost(@NotNull Editor editor) {
        try {
            if (settings.isResetOnFocusLost()) {
                // 焦点丢失时重置为英文
                try {
                    // [修复] setInputMethodState 内部会启动静默期
                    inputMethodManager.setInputMethodState(InputMethodManager.InputMethodState.ENGLISH);
                    stateMonitor.setKnownState(false);
                    updateCursorColor(editor, false);
                } catch (Exception ex) {
                    LOG.warn("focusLost 重置失败: " + ex.getMessage());
                }
            }
        } catch (Exception e) {
            LOG.warn("focusLost 异常: " + e.getMessage());
        }
    }

    /**
     * 启用/禁用自动切换
     */
    public void setAutoSwitchEnabled(boolean enabled) {
        this.isAutoSwitchEnabled.set(enabled);
    }

    /**
     * 是否正在组合输入
     */
    public boolean isComposing() {
        return isComposing;
    }

    /**
     * 手动触发输入法切换
     */
    public void toggleInputMethod() {
        try {
            inputMethodManager.toggleInputMethod();

            if (currentEditor != null) {
                boolean isChinese = inputMethodManager.isChineseInputMethod();
                stateMonitor.setKnownState(isChinese);
                updateIndicator(currentEditor, isChinese, "手动切换");
                updateCursorColor(currentEditor, isChinese);
                updateStatusBar(isChinese, "手动切换", false);
            }
        } catch (Exception e) {
            LOG.warn("toggleInputMethod 失败: " + e.getMessage());
        }
    }

    /**
     * [修复] 同步输入法状态到 UI（由 SmartInputSwitcherPlugin 调用）
     * 在全局切换完成后，同步各项目的指示器/光标颜色/状态栏，避免重复切换
     */
    public void syncInputMethodState(boolean isChinese) {
        try {
            stateMonitor.setKnownState(isChinese);
            if (currentEditor != null && !currentEditor.isDisposed()) {
                updateIndicator(currentEditor, isChinese, "手动切换");
                updateCursorColor(currentEditor, isChinese);
                updateStatusBar(isChinese, "手动切换", false);
            }
        } catch (Exception e) {
            LOG.warn("syncInputMethodState 失败: " + e.getMessage());
        }
    }

    /**
     * 释放资源
     */
    public void dispose() {
        try {
            debounceAlarm.cancelAllRequests();
            verificationAlarm.cancelAllRequests();

            // 停止状态监控
            stateMonitor.dispose();

            // [修复] 先收集所有关联的编辑器，逐一移除监听器，避免只清理 currentEditor
            java.util.Set<Editor> attachedEditors = new java.util.HashSet<>(indicatorMap.keySet());
            for (Editor editor : attachedEditors) {
                try {
                    editor.getCaretModel().removeCaretListener(this);
                    editor.getContentComponent().removeKeyListener(this);
                    editor.getContentComponent().removeFocusListener(this);
                } catch (Exception ignored) {}
            }

            for (InputMethodIndicator indicator : indicatorMap.values()) {
                try { indicator.dispose(); } catch (Exception ignored) {}
            }
            indicatorMap.clear();

            for (CursorColorHandler handler : cursorColorMap.values()) {
                try { handler.dispose(); } catch (Exception ignored) {}
            }
            cursorColorMap.clear();

            for (SymbolReplacer replacer : symbolReplacerMap.values()) {
                try { replacer.dispose(); } catch (Exception ignored) {}
            }
            symbolReplacerMap.clear();

            currentEditor = null;
        } catch (Exception e) {
            LOG.warn("dispose 异常: " + e.getMessage());
        }
    }
}
