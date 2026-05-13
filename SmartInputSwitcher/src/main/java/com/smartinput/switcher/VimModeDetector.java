package com.smartinput.switcher;

import com.intellij.openapi.diagnostic.Logger;

/**
 * Vim 模式检测器
 * 使用反射检测 IdeaVim 插件状态，避免硬依赖
 */
public class VimModeDetector {

    private static final Logger LOG = Logger.getInstance(VimModeDetector.class);

    /** [修复] 缓存 IdeaVim 是否可用，使用 volatile 保证多线程可见性 */
    private static volatile Boolean ideaVimAvailable = null;

    /**
     * 检测 IdeaVim 插件是否已安装且可用
     */
    public static boolean isIdeaVimAvailable() {
        if (ideaVimAvailable == null) {
            try {
                Class.forName("com.maddyhome.idea.vim.VimPlugin");
                ideaVimAvailable = true;
                LOG.info("IdeaVim 插件已检测到");
            } catch (ClassNotFoundException e) {
                ideaVimAvailable = false;
                LOG.debug("IdeaVim 插件未安装");
            } catch (Exception e) {
                ideaVimAvailable = false;
                LOG.warn("检测 IdeaVim 时出错: " + e.getMessage());
            }
        }
        return ideaVimAvailable;
    }

    /**
     * 检测当前是否处于 Vim NORMAL 模式
     * NORMAL 模式和 COMMAND 模式应该使用英文输入法
     */
    public static boolean isVimNormalMode() {
        if (!isIdeaVimAvailable()) return false;

        try {
            // 尝试方式1: VimPlugin.getMode()
            Class<?> vimPluginClass = Class.forName("com.maddyhome.idea.vim.VimPlugin");
            java.lang.reflect.Method getModeMethod = vimPluginClass.getMethod("getMode");
            Object mode = getModeMethod.invoke(null);
            if (mode != null) {
                String modeStr = mode.toString();
                return modeStr.contains("NORMAL") || modeStr.contains("COMMAND");
            }
        } catch (Exception e1) {
            try {
                // 尝试方式2: CommandState (旧版 IdeaVim)
                Class<?> commandStateClass = Class.forName("com.maddyhome.idea.vim.command.CommandState");
                java.lang.reflect.Method getInstanceMethod = commandStateClass.getMethod("getInstance");
                Object commandState = getInstanceMethod.invoke(null);
                if (commandState != null) {
                    java.lang.reflect.Method getModeMethod = commandStateClass.getMethod("getMode");
                    Object mode = getModeMethod.invoke(commandState);
                    if (mode != null) {
                        String modeStr = mode.toString();
                        return modeStr.contains("NORMAL") || modeStr.contains("COMMAND");
                    }
                }
            } catch (Exception e2) {
                LOG.debug("检测 Vim 模式失败: " + e2.getMessage());
            }
        }
        return false;
    }

    /**
     * 检测当前是否处于 Vim INSERT 模式
     */
    public static boolean isVimInsertMode() {
        if (!isIdeaVimAvailable()) return false;

        try {
            Class<?> vimPluginClass = Class.forName("com.maddyhome.idea.vim.VimPlugin");
            java.lang.reflect.Method getModeMethod = vimPluginClass.getMethod("getMode");
            Object mode = getModeMethod.invoke(null);
            if (mode != null) {
                return mode.toString().contains("INSERT");
            }
        } catch (Exception e) {
            // 忽略
        }
        return false;
    }

    /**
     * 重置缓存（当 IdeaVim 插件状态变化时调用）
     */
    public static void resetCache() {
        ideaVimAvailable = null;
    }
}
