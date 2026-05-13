package com.smartinput.switcher;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;

/**
 * 显示 Smart Input Pro 菜单的动作
 */
public class ShowSmartInputMenuAction extends AnAction {

    public ShowSmartInputMenuAction() {
        super("Show Smart Input Pro Menu", "显示 Smart Input Pro 菜单", null);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        if (project == null) return;

        try {
            InputMethodManager imm = InputMethodManager.getInstance();
            boolean isChinese = imm.isChineseInputMethod();

            SmartInputStatusBarWidget widget = findWidget(project);
            if (widget != null) {
                java.awt.Component source = e.getInputEvent().getComponent();
                if (source != null) {
                    JPopupMenu menu = createPopupMenu(project);
                    menu.show(source, 0, source.getHeight());
                }
            }
        } catch (Exception ex) {
            // 静默处理
        }
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        e.getPresentation().setEnabledAndVisible(true);
    }

    private SmartInputStatusBarWidget findWidget(Project project) {
        try {
            com.intellij.openapi.wm.WindowManager wm = com.intellij.openapi.wm.WindowManager.getInstance();
            com.intellij.openapi.wm.IdeFrame frame = wm.getIdeFrame(project);
            if (frame != null && frame.getStatusBar() != null) {
                com.intellij.openapi.wm.StatusBarWidget widget =
                        frame.getStatusBar().getWidget(SmartInputStatusBarWidget.ID);
                if (widget instanceof SmartInputStatusBarWidget) {
                    return (SmartInputStatusBarWidget) widget;
                }
            }
        } catch (Exception e) {
            // 静默处理
        }
        return null;
    }

    private javax.swing.JPopupMenu createPopupMenu(Project project) {
        javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu("Smart Input");
        Settings settings = Settings.getInstance();

        javax.swing.JMenuItem toggleAutoSwitchItem = new javax.swing.JMenuItem(
                settings.isAutoSwitchEnabled() ? "禁用自动切换" : "启用自动切换"
        );
        toggleAutoSwitchItem.addActionListener(ev -> {
            settings.setAutoSwitchEnabled(!settings.isAutoSwitchEnabled());
        });
        menu.add(toggleAutoSwitchItem);

        javax.swing.JMenuItem toggleEnabledItem = new javax.swing.JMenuItem(
                settings.isEnabled() ? "禁用 Smart Input" : "启用 Smart Input"
        );
        toggleEnabledItem.addActionListener(ev -> {
            settings.setEnabled(!settings.isEnabled());
        });
        menu.add(toggleEnabledItem);

        menu.addSeparator();

        javax.swing.JMenuItem toggleInputItem = new javax.swing.JMenuItem("切换输入法");
        toggleInputItem.addActionListener(ev -> {
            InputMethodManager.getInstance().toggleInputMethod();
        });
        menu.add(toggleInputItem);

        menu.addSeparator();

        javax.swing.JMenuItem settingsItem = new javax.swing.JMenuItem("打开设置");
        settingsItem.addActionListener(ev -> {
            com.intellij.openapi.options.ShowSettingsUtil.getInstance().showSettingsDialog(project, "Smart Input Switcher");
        });
        menu.add(settingsItem);

        return menu;
    }
}
