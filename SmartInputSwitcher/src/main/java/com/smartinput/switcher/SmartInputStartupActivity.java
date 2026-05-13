package com.smartinput.switcher;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.ProjectActivity;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 插件启动活动
 * 确保插件在项目打开时立即初始化，触发 EditorFactoryListener 注册
 *
 * [修复] 解决 Application Service 懒加载导致插件不生效的问题：
 * SmartInputSwitcherPlugin 作为 applicationService 是懒加载的，
 * 如果没有此启动活动，构造函数中的 initPlugin() 永远不会执行，
 * EditorFactoryListener 不会被注册，自动切换功能完全不工作。
 */
public class SmartInputStartupActivity implements ProjectActivity {

    @NotNull
    @Override
    public Object execute(@NotNull Project project, @NotNull Continuation<? super Unit> continuation) {
        try {
            // 触发 SmartInputSwitcherPlugin 初始化（单例获取会触发构造函数 → initPlugin）
            SmartInputSwitcherPlugin plugin = SmartInputSwitcherPlugin.getInstance();
            if (plugin.isInitialized()) {
                plugin.attachToProject(project);
            }
        } catch (Exception e) {
            com.intellij.openapi.diagnostic.Logger.getInstance(SmartInputStartupActivity.class)
                    .error("Smart Input Switcher 启动活动执行失败", e);
        }
        return new Object();
    }

}
