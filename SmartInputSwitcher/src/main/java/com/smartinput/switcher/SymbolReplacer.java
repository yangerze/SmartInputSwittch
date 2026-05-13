package com.smartinput.switcher;

import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 中文符号自动替换器
 * 在代码区域自动将中文符号替换为英文符号
 */
public class SymbolReplacer implements DocumentListener {

    private static final Logger LOG = Logger.getInstance(SymbolReplacer.class);

    /** 中文符号 → 英文符号 映射 */
    private static final Map<String, String> CODE_SYMBOL_MAP = new LinkedHashMap<>();

    /** Markdown 专用符号映射 */
    private static final Map<String, String> MARKDOWN_SYMBOL_MAP = new LinkedHashMap<>();

    static {
        // 代码区域通用替换
        CODE_SYMBOL_MAP.put("【", "[");
        CODE_SYMBOL_MAP.put("】", "]");
        CODE_SYMBOL_MAP.put("（", "(");
        CODE_SYMBOL_MAP.put("）", ")");
        CODE_SYMBOL_MAP.put("｛", "{");
        CODE_SYMBOL_MAP.put("｝", "}");
        CODE_SYMBOL_MAP.put("；", ";");
        CODE_SYMBOL_MAP.put("：", ":");
        CODE_SYMBOL_MAP.put("，", ",");
        CODE_SYMBOL_MAP.put("。", ".");
        CODE_SYMBOL_MAP.put("＜", "<");
        CODE_SYMBOL_MAP.put("＞", ">");
        CODE_SYMBOL_MAP.put("！", "!");
        CODE_SYMBOL_MAP.put("＂", "\"");
        CODE_SYMBOL_MAP.put("＇", "'");

        // Markdown 专用替换（用于链接语法等）
        MARKDOWN_SYMBOL_MAP.put("【", "[");
        MARKDOWN_SYMBOL_MAP.put("】", "]");
        MARKDOWN_SYMBOL_MAP.put("（", "(");
        MARKDOWN_SYMBOL_MAP.put("）", ")");
    }

    private final Project project;
    private final Editor editor;
    private final Settings settings;
    private volatile boolean isReplacing = false;

    public SymbolReplacer(@NotNull Project project, @NotNull Editor editor) {
        this.project = project;
        this.editor = editor;
        this.settings = Settings.getInstance();
    }

    @Override
    public void documentChanged(@NotNull DocumentEvent event) {
        if (isReplacing) return;
        if (!settings.isEnableSymbolReplacement()) return;
        if (!settings.isEnabled()) return;

        try {
            String newText = event.getNewFragment().toString();
            if (newText.isEmpty()) return;

            // 检查是否输入了中文符号
            Map<String, String> symbolMap = getSymbolMap();

            String replacement = symbolMap.get(newText);
            if (replacement == null) return;

            // 检查光标位置是否在代码区域（注释和字符串中不替换）
            if (shouldSkipReplacement(event)) return;

            // 执行替换
            isReplacing = true;
            try {
                Document document = event.getDocument();
                int offset = event.getOffset();

                WriteCommandAction.runWriteCommandAction(project, () -> {
                    try {
                        document.deleteString(offset, offset + newText.length());
                        document.insertString(offset, replacement);
                    } catch (Exception e) {
                        LOG.warn("符号替换失败: " + e.getMessage());
                    }
                });
            } finally {
                isReplacing = false;
            }
        } catch (Exception e) {
            LOG.warn("SymbolReplacer 处理异常: " + e.getMessage());
            isReplacing = false;
        }
    }

    /**
     * 获取当前文件适用的符号映射
     */
    private Map<String, String> getSymbolMap() {
        String extension = ContextAnalyzer.getFileExtension(editor);
        if ("md".equalsIgnoreCase(extension)) {
            return MARKDOWN_SYMBOL_MAP;
        }
        return CODE_SYMBOL_MAP;
    }

    /**
     * 判断是否应该跳过替换（在注释或字符串中不替换）
     */
    private boolean shouldSkipReplacement(@NotNull DocumentEvent event) {
        try {
            int offset = event.getOffset();
            Document document = event.getDocument();
            String text = document.getText();

            // 大文件性能保护
            if (text.length() > 100_000) {
                // [修复] 扩大上下文范围，确保边界处的注释/字符串检测准确性
                // 原范围 ±5000 可能在多行注释/字符串边界处误判
                int start = Math.max(0, offset - 20000);
                int end = Math.min(text.length(), offset + 5000);
                text = text.substring(start, end);
                offset = offset - start;
            }

            // 在注释中不替换（注释中可能需要中文符号）
            String extension = ContextAnalyzer.getFileExtension(editor);
            if (ContextAnalyzer.isInsideLineComment(text, offset, extension)) {
                return true;
            }
            if (ContextAnalyzer.isInsideBlockComment(text, offset)) {
                return true;
            }
            if (ContextAnalyzer.isInsideDocComment(text, offset)) {
                return true;
            }

            // 在字符串中不替换
            if (ContextAnalyzer.isInsideString(text, offset, extension)) {
                return true;
            }

        } catch (Exception e) {
            LOG.warn("检查替换位置失败: " + e.getMessage());
        }
        return false;
    }

    /**
     * 释放资源
     * [修复] 从 Document 移除 DocumentListener，避免内存泄漏
     */
    public void dispose() {
        try {
            if (editor != null && !editor.isDisposed()) {
                editor.getDocument().removeDocumentListener(this);
            }
        } catch (Exception e) {
            LOG.debug("移除 DocumentListener 失败: " + e.getMessage());
        }
    }
}
