package com.smartinput.switcher;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

/**
 * 手动切换输入法的动作
 */
public class ToggleInputMethodAction extends AnAction {

    private static final Logger LOG = Logger.getInstance(ToggleInputMethodAction.class);

    public ToggleInputMethodAction() {
        super("切换输入法", "手动切换中/英文输入法", null);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        LOG.info("手动切换输入法动作触发");

        try {
            Project project = e.getProject();
            if (project != null) {
                SmartInputSwitcherPlugin plugin = SmartInputSwitcherPlugin.getInstance();
                if (plugin != null && plugin.isInitialized()) {
                    SmartEditorListener listener = plugin.getListenerForProject(project);
                    if (listener != null) {
                        listener.setAutoSwitchEnabled(false);
                        listener.toggleInputMethod();
                        listener.setAutoSwitchEnabled(Settings.getInstance().isAutoSwitchEnabled());
                        showNotification(project, InputMethodManager.getInstance().isChineseInputMethod());
                        return;
                    }
                }
            }

            InputMethodManager.getInstance().toggleInputMethod();
            if (project != null) {
                showNotification(project, InputMethodManager.getInstance().isChineseInputMethod());
            }
        } catch (Exception ex) {
            LOG.error("手动切换输入法失败: " + ex.getMessage(), ex);
        }
    }

    private void showNotification(@NotNull Project project, boolean isChinese) {
        try {
            String message = isChinese ? "已切换到：中文输入法" : "已切换到：英文输入法";

            com.intellij.notification.NotificationGroup notificationGroup =
                    com.intellij.notification.NotificationGroupManager.getInstance()
                            .getNotificationGroup("Smart.Input.Switcher.Notifications");

            com.intellij.notification.Notification notification =
                    notificationGroup.createNotification(
                            "Smart Input Switcher",
                            message,
                            com.intellij.notification.NotificationType.INFORMATION
                    );
            notification.notify(project);
        } catch (Exception e) {
            LOG.warn("显示通知失败: " + e.getMessage());
        }
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        Settings settings = Settings.getInstance();
        e.getPresentation().setEnabled(settings.isEnabled() && e.getProject() != null);
    }
}
