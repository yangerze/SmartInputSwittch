package com.smartinput.switcher;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.colors.EditorColors;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.ui.JBColor;
import org.jetbrains.annotations.NotNull;

import java.awt.*;

/**
 * 光标颜色处理器
 * 根据输入法状态改变光标颜色（传统方式，可能有延迟和闪烁）
 */
public class CursorColorHandler {

    private static final Logger LOG = Logger.getInstance(CursorColorHandler.class);

    private final Editor editor;
    private Color originalCaretColor;
    private boolean colorApplied = false;

    public CursorColorHandler(@NotNull Editor editor) {
        this.editor = editor;
        saveOriginalCaretColor();
    }

    /**
     * 保存原始光标颜色
     */
    private void saveOriginalCaretColor() {
        try {
            EditorColorsScheme scheme = editor.getColorsScheme();
            if (scheme != null) {
                originalCaretColor = scheme.getColor(EditorColors.CARET_COLOR);
            }
            if (originalCaretColor == null) {
                EditorColorsScheme globalScheme = EditorColorsManager.getInstance().getGlobalScheme();
                originalCaretColor = globalScheme.getColor(EditorColors.CARET_COLOR);
            }
            if (originalCaretColor == null) {
                originalCaretColor = JBColor.BLACK;
            }
        } catch (Exception e) {
            LOG.debug("保存原始光标颜色失败: " + e.getMessage());
            originalCaretColor = JBColor.BLACK;
        }
    }

    /**
     * 更新光标颜色
     */
    public void update(boolean isChinese) {
        try {
            Settings settings = Settings.getInstance();
            if (!settings.isShowCursorColor()) {
                restoreColor();
                return;
            }

            if (editor.isDisposed()) {
                return;
            }

            // [修复] 只有当该编辑器是当前活动编辑器时才修改光标颜色
            // 原因：editor.getColorsScheme() 通常返回全局共享的 ColorScheme
            // 在一个编辑器中修改会影响所有其他编辑器的光标颜色
            // 通过检查是否为当前选中的编辑器，避免跨编辑器颜色污染
            if (!isActiveEditor()) {
                return;
            }

            Color targetColor = isChinese ? settings.getChineseCursorColor() : settings.getEnglishCursorColor();
            setCaretColor(targetColor);
            colorApplied = true;
        } catch (Exception e) {
            LOG.warn("更新光标颜色失败: " + e.getMessage());
        }
    }

    /**
     * [修复] 检查此编辑器是否是当前活动的编辑器
     * 避免在非活动编辑器上修改全局 ColorScheme 导致跨编辑器污染
     */
    private boolean isActiveEditor() {
        try {
            // 检查编辑器是否有焦点或属于当前项目
            if (!editor.getComponent().isShowing()) {
                return false;
            }
            // 进一步检查：确认这个编辑器是当前选中项目的选中编辑器
            com.intellij.openapi.project.Project editorProject = editor.getProject();
            if (editorProject == null) return false;

            com.intellij.openapi.fileEditor.FileEditorManager fileEditorManager =
                    com.intellij.openapi.fileEditor.FileEditorManager.getInstance(editorProject);
            return editor == fileEditorManager.getSelectedTextEditor();
        } catch (Exception e) {
            LOG.debug("检查编辑器活跃状态失败: " + e.getMessage());
            return false;
        }
    }

    /**
     * 设置光标颜色
     */
    private void setCaretColor(@NotNull Color color) {
        try {
            if (editor.isDisposed()) {
                return;
            }
            EditorColorsScheme scheme = editor.getColorsScheme();
            if (scheme != null) {
                scheme.setColor(EditorColors.CARET_COLOR, color);
            }
        } catch (Exception e) {
            LOG.debug("设置光标颜色失败: " + e.getMessage());
        }
    }

    /**
     * 恢复原始光标颜色
     */
    public void restoreColor() {
        if (colorApplied && !editor.isDisposed()) {
            try {
                setCaretColor(originalCaretColor);
                colorApplied = false;
            } catch (Exception e) {
                LOG.debug("恢复光标颜色失败: " + e.getMessage());
            }
        }
    }

    /**
     * 释放资源
     */
    public void dispose() {
        restoreColor();
    }
}
