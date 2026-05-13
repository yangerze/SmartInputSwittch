package com.smartinput.switcher;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 输入法状态监控器
 * 定期检测输入法状态，当用户手动切换输入法时（如按 Shift 切换）也能识别并更新指示器
 *
 * [修复] 新增静默期支持：自动切换后 500ms 内跳过轮询，防止覆盖切换结果
 * [修复2] 新增自动切换目标追踪：区分"自动切换失败"和"真正手动切换"
 *        当轮询检测到状态与自动切换目标矛盾时，不报告为"手动切换"
 */
public class InputMethodStateMonitor {

    private static final Logger LOG = Logger.getInstance(InputMethodStateMonitor.class);

    /** 监控间隔（毫秒） */
    private static final int POLL_INTERVAL_MS = 300;

    /** 自动切换验证期（毫秒）：此期间内状态变化不视为手动切换 */
    private static final long AUTO_SWITCH_VERIFICATION_MS = 2000;

    private final InputMethodManager inputMethodManager;
    private final Settings settings;
    private final Project project;

    /** 上次已知的输入法状态 */
    private volatile boolean lastKnownChinese = false;

    /** [修复2] 最近一次自动切换的目标状态（null 表示无待验证的自动切换） */
    private volatile Boolean lastAutoSwitchTarget = null;

    /** [修复2] 最近一次自动切换的时间 */
    private volatile long lastAutoSwitchTime = 0;

    /** 监控定时器 */
    private Timer pollTimer;

    /** 编辑器回调 */
    private final Map<Editor, StateChangeListener> listeners = new ConcurrentHashMap<>();

    /**
     * 状态变化监听器
     */
    public interface StateChangeListener {
        void onInputMethodStateChanged(boolean isChinese, String reason);
    }

    public InputMethodStateMonitor(@NotNull Project project) {
        this.project = project;
        this.inputMethodManager = InputMethodManager.getInstance();
        this.settings = Settings.getInstance();
    }

    /**
     * 启动监控
     */
    public void start() {
        if (pollTimer != null && pollTimer.isRunning()) return;

        try {
            lastKnownChinese = inputMethodManager.isChineseInputMethod();
        } catch (Exception e) {
            lastKnownChinese = false;
        }

        pollTimer = new Timer(POLL_INTERVAL_MS, e -> pollInputMethodState());
        pollTimer.setRepeats(true);
        pollTimer.setCoalesce(true);
        pollTimer.start();

        LOG.info("输入法状态监控已启动");
    }

    /**
     * 停止监控
     */
    public void stop() {
        if (pollTimer != null) {
            pollTimer.stop();
            pollTimer = null;
        }
        LOG.info("输入法状态监控已停止");
    }

    /**
     * 添加编辑器状态变化监听
     */
    public void addListener(@NotNull Editor editor, @NotNull StateChangeListener listener) {
        listeners.put(editor, listener);
    }

    /**
     * 移除编辑器状态变化监听
     */
    public void removeListener(@NotNull Editor editor) {
        listeners.remove(editor);
    }

    /**
     * [修复] 轮询输入法状态
     * 新增：在方法开头检查静默期，自动切换后的静默期内直接跳过
     *
     * [修复2] 区分"自动切换失败"和"真正手动切换"：
     * - 如果状态变化与自动切换目标一致 → 自动切换延迟生效，报告"自动切换"
     * - 如果状态变化与自动切换目标矛盾且在验证期内 → 自动切换失败，报告"自动切换"（非手动切换）
     * - 如果无自动切换目标或验证期已过 → 真正的手动切换，报告"手动切换"
     */
    private void pollInputMethodState() {
        if (!settings.isEnabled()) return;
        if (inputMethodManager.isInSilentPeriod()) {
            LOG.debug("处于静默期内，跳过本次轮询");
            return;
        }

        try {
            boolean currentChinese = inputMethodManager.isChineseInputMethod();

            if (currentChinese != lastKnownChinese) {
                // [修复2] 检查是否与最近自动切换有关
                Boolean autoTarget = lastAutoSwitchTarget;
                long autoTime = lastAutoSwitchTime;

                if (autoTarget != null) {
                    long timeSinceAutoSwitch = System.currentTimeMillis() - autoTime;

                    if (currentChinese == autoTarget) {
                        // 自动切换延迟生效（状态与目标一致）
                        LOG.info("自动切换延迟生效: " + (currentChinese ? "中文" : "英文"));
                        lastKnownChinese = currentChinese;
                        lastAutoSwitchTarget = null;
                        notifyListeners(currentChinese, "自动切换");
                        updateStatusBar(currentChinese, "自动切换", true);
                        return;
                    } else if (timeSinceAutoSwitch < AUTO_SWITCH_VERIFICATION_MS) {
                        // 自动切换未生效（状态与目标矛盾，但在验证期内）
                        // 这不是手动切换，而是切换失败
                        LOG.info("自动切换未生效 (目标: " + (autoTarget ? "中文" : "英文")
                                + ", 实际: " + (currentChinese ? "中文" : "英文") + ")");
                        lastKnownChinese = currentChinese;
                        lastAutoSwitchTarget = null;
                        notifyListeners(currentChinese, "自动切换");
                        updateStatusBar(currentChinese, "自动切换", true);
                        return;
                    }
                    // 验证期已过，视为手动切换
                }

                // 真正的手动切换
                LOG.info("检测到输入法状态变化: " + (currentChinese ? "中文" : "英文") + " (手动切换)");
                lastKnownChinese = currentChinese;
                lastAutoSwitchTarget = null;
                notifyListeners(currentChinese, "手动切换");
                updateStatusBar(currentChinese, "手动切换", false);
            }
        } catch (Exception e) {
            LOG.debug("轮询输入法状态异常: " + e.getMessage());
        }
    }

    /**
     * [修复2] 通知所有监听器状态变化
     */
    private void notifyListeners(boolean isChinese, String reason) {
        for (Map.Entry<Editor, StateChangeListener> entry : listeners.entrySet()) {
            Editor editor = entry.getKey();
            if (editor.isDisposed()) {
                listeners.remove(editor);
                continue;
            }
            try {
                entry.getValue().onInputMethodStateChanged(isChinese, reason);
            } catch (Exception ex) {
                LOG.warn("通知状态变化失败: " + ex.getMessage());
            }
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

    /**
     * 设置当前已知状态（由自动切换调用）
     * [修复] 此方法由 SmartEditorListener 在自动切换后调用，同步状态避免误报
     * [修复2] 同时记录自动切换目标，用于区分切换失败和手动切换
     */
    public void setKnownState(boolean isChinese) {
        this.lastKnownChinese = isChinese;
        this.lastAutoSwitchTarget = isChinese;
        this.lastAutoSwitchTime = System.currentTimeMillis();
    }

    /**
     * [修复2] 清除自动切换目标标记
     * 当自动切换验证完成或失败后调用，避免后续状态变化被误判
     */
    public void clearAutoSwitchTarget() {
        this.lastAutoSwitchTarget = null;
    }

    /**
     * 释放资源
     */
    public void dispose() {
        stop();
        listeners.clear();
    }
}
