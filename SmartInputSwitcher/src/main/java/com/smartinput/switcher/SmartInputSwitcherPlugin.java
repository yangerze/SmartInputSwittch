package com.smartinput.switcher;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.EditorFactoryEvent;
import com.intellij.openapi.editor.event.EditorFactoryListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Smart Input Switcher 插件主类
 * Application 级别服务，作为插件入口
 */
@Service(Service.Level.APP)
public final class SmartInputSwitcherPlugin implements EditorFactoryListener, Disposable {

    private static final Logger LOG = Logger.getInstance(SmartInputSwitcherPlugin.class);

    private final Map<Project, SmartEditorListener> projectListeners = new ConcurrentHashMap<>();
    private volatile InputMethodManager inputMethodManager;
    private volatile boolean initialized = false;

    public SmartInputSwitcherPlugin() {
        initPlugin();
    }

    private void initPlugin() {
        LOG.info("Smart Input Switcher 插件初始化开始");

        try {
            inputMethodManager = InputMethodManager.getInstance();
            EditorFactory.getInstance().addEditorFactoryListener(this, this);

            // 为已打开的项目关联监听器
            Project[] openProjects = ProjectManager.getInstance().getOpenProjects();
            for (Project project : openProjects) {
                attachToProject(project);
            }

            // 设置输入法类型
            Settings settings = Settings.getInstance();
            inputMethodManager.setWindowsInputMethod(settings.getWindowsInputMethod());

            initialized = true;
            LOG.info("Smart Input Switcher 插件初始化完成");

        } catch (Exception e) {
            LOG.error("Smart Input Switcher 插件初始化失败: " + e.getMessage(), e);
            initialized = false;
        }
    }

    @NotNull
    public static SmartInputSwitcherPlugin getInstance() {
        return ApplicationManager.getApplication().getService(SmartInputSwitcherPlugin.class);
    }

    /**
     * 关联到项目
     */
    public void attachToProject(@NotNull Project project) {
        if (!initialized) return;

        try {
            if (projectListeners.containsKey(project)) return;

            SmartEditorListener listener = new SmartEditorListener(project);
            projectListeners.put(project, listener);

            LOG.info("已关联项目: " + project.getName());

            Editor[] openEditors = EditorFactory.getInstance().getAllEditors();
            for (Editor editor : openEditors) {
                if (project.equals(editor.getProject())) {
                    listener.attachToEditor(editor);
                }
            }
        } catch (Exception e) {
            LOG.error("关联项目失败: " + project.getName() + " - " + e.getMessage(), e);
        }
    }

    /**
     * 解除项目关联
     */
    public void detachFromProject(@NotNull Project project) {
        SmartEditorListener listener = projectListeners.remove(project);
        if (listener != null) {
            listener.dispose();
            LOG.info("已解除项目关联: " + project.getName());
        }
    }

    @NotNull
    public SmartEditorListener getListenerForProject(@NotNull Project project) {
        return projectListeners.computeIfAbsent(project, p -> new SmartEditorListener(p));
    }

    // ==================== EditorFactoryListener 实现 ====================

    @Override
    public void editorCreated(@NotNull EditorFactoryEvent event) {
        try {
            Editor editor = event.getEditor();
            Project project = editor.getProject();
            if (project == null || !project.isInitialized()) return;

            Settings settings;
            try {
                settings = Settings.getInstance();
            } catch (Exception e) {
                return;
            }

            if (!settings.isEnabled()) return;

            SmartEditorListener listener = projectListeners.get(project);
            if (listener != null) {
                listener.attachToEditor(editor);
            }
        } catch (Exception e) {
            LOG.error("editorCreated 处理失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void editorReleased(@NotNull EditorFactoryEvent event) {
        try {
            Editor editor = event.getEditor();
            Project project = editor.getProject();
            if (project == null) return;

            SmartEditorListener listener = projectListeners.get(project);
            if (listener != null) {
                listener.detachFromEditor(editor);
            }
        } catch (Exception e) {
            LOG.error("editorReleased 处理失败: " + e.getMessage(), e);
        }
    }

    // ==================== 公共方法 ====================

    public String getCurrentInputMethodStatus() {
        if (inputMethodManager == null) return "未知";
        try {
            InputMethodManager.InputMethodState state = inputMethodManager.getCurrentState();
            return state == InputMethodManager.InputMethodState.CHINESE ? "中文" : "英文";
        } catch (Exception e) {
            return "未知";
        }
    }

    public void toggleInputMethod() {
        if (inputMethodManager != null) {
            try {
                // [修复] 先执行一次切换（只切换一次，避免多项目循环切换导致状态抵消）
                inputMethodManager.toggleInputMethod();
                boolean isChinese = inputMethodManager.isChineseInputMethod();

                Settings settings = Settings.getInstance();
                // 同步所有项目的监听器状态（不再重复切换）
                for (SmartEditorListener listener : projectListeners.values()) {
                    listener.syncInputMethodState(isChinese);
                }
            } catch (Exception e) {
                LOG.error("手动切换输入法失败: " + e.getMessage(), e);
            }
        }
    }

    public boolean isInitialized() {
        return initialized;
    }

    @Override
    public void dispose() {
        LOG.info("Smart Input Switcher 插件开始释放");
        try {
            for (SmartEditorListener listener : projectListeners.values()) {
                try { listener.dispose(); } catch (Exception ignored) {}
            }
            projectListeners.clear();
            initialized = false;
        } catch (Exception e) {
            LOG.error("Smart Input Switcher 插件释放失败: " + e.getMessage(), e);
        }
    }
}
