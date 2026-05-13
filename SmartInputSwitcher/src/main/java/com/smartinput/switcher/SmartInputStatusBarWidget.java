package com.smartinput.switcher;

import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.StatusBar;
import com.intellij.openapi.wm.StatusBarWidget;
import com.intellij.util.Consumer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;

/**
 * 状态栏组件
 * 显示当前输入法状态和切换详情
 */
public class SmartInputStatusBarWidget implements StatusBarWidget, StatusBarWidget.TextPresentation {

    public static final String ID = "SmartInputStatusBarWidget";

    private final Project project;
    private StatusBar statusBar;

    /** 当前输入法是否为中文 */
    private volatile boolean currentIsChinese = false;

    /** 上次切换原因 */
    private volatile String lastReason = "";

    /** 上次是否由自动切换触发 */
    private volatile boolean lastIsAutoSwitch = true;

    public SmartInputStatusBarWidget(@NotNull Project project) {
        this.project = project;
    }

    /**
     * 更新状态显示
     */
    public void updateState(boolean isChinese, @NotNull String reason, boolean isAutoSwitch) {
        this.currentIsChinese = isChinese;
        this.lastReason = reason;
        this.lastIsAutoSwitch = isAutoSwitch;

        if (statusBar != null) {
            try {
                statusBar.updateWidget(ID);
            } catch (Exception e) {
                // 静默处理
            }
        }
    }

    // ==================== StatusBarWidget 实现 ====================

    @NotNull
    @Override
    public String ID() {
        return ID;
    }

    @Override
    public void install(@NotNull StatusBar statusBar) {
        this.statusBar = statusBar;
    }

    @Override
    public void dispose() {
        this.statusBar = null;
    }

    @Nullable
    @Override
    public WidgetPresentation getPresentation() {
        return this;
    }

    // ==================== TextPresentation 实现 ====================

    @NotNull
    @Override
    public String getText() {
        Settings settings = Settings.getInstance();
        String stateText = currentIsChinese ? "中文" : "EN";

        if (settings.isShowSwitchDetailsInStatusBar() && !lastReason.isEmpty()) {
            return "Smart Input: " + stateText + " [" + lastReason + "]";
        }
        return "Smart Input: " + stateText;
    }

    @Override
    public float getAlignment() {
        return Component.CENTER_ALIGNMENT;
    }

    @Nullable
    @Override
    public String getTooltipText() {
        String stateText = currentIsChinese ? "中文输入法" : "英文输入法";
        String switchType = lastIsAutoSwitch ? "自动切换" : "手动切换";
        return stateText + " (" + switchType + ") - 点击打开菜单";
    }

    @Nullable
    @Override
    public Consumer<MouseEvent> getClickConsumer() {
        return mouseEvent -> {
            try {
                JPopupMenu menu = createPopupMenu();
                menu.show(mouseEvent.getComponent(), mouseEvent.getX(), mouseEvent.getY());
            } catch (Exception e) {
                // 静默处理
            }
        };
    }

    // ==================== 菜单 ====================

    private JPopupMenu createPopupMenu() {
        JPopupMenu menu = new JPopupMenu("Smart Input");

        Settings settings = Settings.getInstance();

        // 启用/禁用自动切换
        JMenuItem toggleAutoSwitchItem = new JMenuItem(
                settings.isAutoSwitchEnabled() ? "禁用自动切换" : "启用自动切换"
        );
        toggleAutoSwitchItem.addActionListener(e -> {
            settings.setAutoSwitchEnabled(!settings.isAutoSwitchEnabled());
            if (statusBar != null) {
                statusBar.updateWidget(ID);
            }
        });
        menu.add(toggleAutoSwitchItem);

        // 启用/禁用插件
        JMenuItem toggleEnabledItem = new JMenuItem(
                settings.isEnabled() ? "禁用 Smart Input" : "启用 Smart Input"
        );
        toggleEnabledItem.addActionListener(e -> {
            settings.setEnabled(!settings.isEnabled());
            if (statusBar != null) {
                statusBar.updateWidget(ID);
            }
        });
        menu.add(toggleEnabledItem);

        menu.addSeparator();

        // 手动切换输入法
        JMenuItem toggleInputItem = new JMenuItem("切换输入法");
        toggleInputItem.addActionListener(e -> {
            try {
                InputMethodManager.getInstance().toggleInputMethod();
                boolean isChinese = InputMethodManager.getInstance().isChineseInputMethod();
                updateState(isChinese, "手动切换", false);
            } catch (Exception ex) {
                // 静默处理
            }
        });
        menu.add(toggleInputItem);

        menu.addSeparator();

        // 打开设置
        JMenuItem settingsItem = new JMenuItem("打开设置");
        settingsItem.addActionListener(e -> {
            try {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, "Smart Input Switcher");
            } catch (Exception ex) {
                // 静默处理
            }
        });
        menu.add(settingsItem);

        return menu;
    }
}
