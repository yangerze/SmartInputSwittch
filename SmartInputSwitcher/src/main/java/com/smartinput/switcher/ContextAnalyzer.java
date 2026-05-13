package com.smartinput.switcher;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 上下文分析器
 * 分析光标所在位置应该使用什么输入法
 */
public class ContextAnalyzer {

    private static final Logger LOG = Logger.getInstance(ContextAnalyzer.class);

    /** 最大分析的文本长度 */
    private static final int MAX_ANALYSIS_LENGTH = 100_000;

    /** 光标前后各取多少字符用于上下文分析（大文件时） */
    private static final int CONTEXT_RANGE = 5000;

    /** [优化] 缓存已编译的正则 Pattern，避免每次 analyze 都重新编译 */
    private static final ConcurrentHashMap<String, Pattern> patternCache = new ConcurrentHashMap<>();

    /** [优化] Pattern 缓存最大容量，防止规则频繁变更导致缓存膨胀 */
    private static final int MAX_PATTERN_CACHE_SIZE = 100;

    // ==================== 状态机上下文常量 ====================
    private static final int CTX_NORMAL = 0;
    private static final int CTX_DOUBLE_QUOTE = 1;
    private static final int CTX_SINGLE_QUOTE = 2;
    private static final int CTX_BACK_QUOTE = 3;
    private static final int CTX_TRIPLE_DOUBLE = 4;
    private static final int CTX_TRIPLE_SINGLE = 5;
    private static final int CTX_LINE_COMMENT = 6;
    private static final int CTX_BLOCK_COMMENT = 7;

    /** 支持的文件扩展名 */
    private static final Set<String> SUPPORTED_EXTENSIONS = new HashSet<>(Arrays.asList(
            // 代码文件
            "js", "java", "kt", "groovy", "php", "cpp", "c", "cc",
            // Python 文件
            "py", "gd", "pyw", "pyi", "pyx", "pxd", "pxi", "rpy",
            // HTML/XML 文件
            "html", "htm", "xml", "xhtml", "jsp", "asp", "aspx", "vue",
            // SQL 文件
            "sql",
            // Markdown
            "md",
            // 其他
            "ts", "tsx", "jsx", "rb", "go", "rs", "swift", "scala", "sh", "bash", "zsh",
            "yaml", "yml", "json", "toml", "ini", "cfg", "conf", "properties",
            "css", "scss", "less", "sass"
    ));

    /**
     * 代码上下文类型
     */
    public enum CodeContext {
        CODE,           // 代码区域 - 英文
        LINE_COMMENT,   // 单行注释 - 中文（可配置）
        BLOCK_COMMENT,  // 块注释 - 中文（可配置）
        DOC_COMMENT,    // 文档注释 - 中文（可配置）
        STRING,         // 字符串 - 中文（可配置）
        TEMPLATE,       // 模板字符串 - 中文（可配置）
        REGEX,          // 正则表达式 - 英文
        CUSTOM_RULE     // 自定义规则匹配
    }

    /**
     * 分析结果
     */
    public static class AnalysisResult {
        private final CodeContext context;
        private final boolean shouldUseChinese;
        private final String reason;

        public AnalysisResult(CodeContext context, boolean shouldUseChinese, String reason) {
            this.context = context;
            this.shouldUseChinese = shouldUseChinese;
            this.reason = reason;
        }

        public CodeContext getContext() { return context; }
        public boolean shouldUseChinese() { return shouldUseChinese; }
        public String getReason() { return reason; }
    }

    /**
     * 分析当前光标位置应该使用什么输入法
     */
    @NotNull
    public static AnalysisResult analyze(@NotNull Editor editor, @NotNull Settings settings) {
        try {
            Document document = editor.getDocument();
            int docLength = document.getTextLength();
            int offset = editor.getCaretModel().getOffset();

            if (offset < 0 || offset > docLength) {
                return new AnalysisResult(CodeContext.CODE, false, "代码区域");
            }

            // 检查 Vim 模式
            if (settings.isEnableVimModeSupport() && VimModeDetector.isVimNormalMode()) {
                return new AnalysisResult(CodeContext.CODE, false, "Vim NORMAL 模式");
            }

            // 检查文件类型是否支持
            if (!isSupportedFileType(editor)) {
                return new AnalysisResult(CodeContext.CODE, false, "不支持的文件类型");
            }

            // 获取分析文本
            String text;
            int analysisOffset;
            if (docLength <= MAX_ANALYSIS_LENGTH) {
                text = document.getText();
                analysisOffset = offset;
            } else {
                int start = Math.max(0, offset - CONTEXT_RANGE);
                int end = Math.min(docLength, offset + CONTEXT_RANGE);
                CharSequence seq = document.getCharsSequence().subSequence(start, end);
                text = seq.toString();
                analysisOffset = offset - start;
            }

            if (analysisOffset < 0 || analysisOffset > text.length()) {
                return new AnalysisResult(CodeContext.CODE, false, "代码区域");
            }

            // 检查自定义正则规则
            String customMatch = matchCustomRules(text, analysisOffset, settings);
            if (customMatch != null) {
                return new AnalysisResult(CodeContext.CUSTOM_RULE, true, customMatch);
            }

            // 获取文件扩展名，用于决定注释风格
            String extension = getFileExtension(editor);

            // 按优先级分析上下文
            // 1. 检查是否在字符串内
            if (isInsideString(text, analysisOffset, extension)) {
                boolean useChinese = !settings.isEnglishInStrings();
                return new AnalysisResult(CodeContext.STRING, useChinese, "字符串");
            }

            // 2. 检查是否在文档注释内
            if (isInsideDocComment(text, analysisOffset)) {
                boolean useChinese = !settings.isEnglishInComments();
                return new AnalysisResult(CodeContext.DOC_COMMENT, useChinese, "文档注释");
            }

            // 3. 检查是否在块注释内
            if (isInsideBlockComment(text, analysisOffset)) {
                boolean useChinese = !settings.isEnglishInComments();
                return new AnalysisResult(CodeContext.BLOCK_COMMENT, useChinese, "块注释");
            }

            // 4. 检查是否在单行注释内
            if (isInsideLineComment(text, analysisOffset, extension)) {
                boolean useChinese = !settings.isEnglishInComments();
                return new AnalysisResult(CodeContext.LINE_COMMENT, useChinese, "注释");
            }

            // 5. 检查是否在模板字符串或正则表达式中
            if (isInsideTemplateOrRegex(text, analysisOffset)) {
                return new AnalysisResult(CodeContext.REGEX, false, "正则表达式");
            }

            // 6. 代码区域 - 英文
            return new AnalysisResult(CodeContext.CODE, false, "代码区域");

        } catch (Exception e) {
            LOG.warn("上下文分析异常: " + e.getMessage());
            return new AnalysisResult(CodeContext.CODE, false, "代码区域");
        }
    }

    /**
     * 检查文件类型是否支持
     */
    public static boolean isSupportedFileType(@NotNull Editor editor) {
        String ext = getFileExtension(editor);
        return ext != null && SUPPORTED_EXTENSIONS.contains(ext.toLowerCase());
    }

    /**
     * 获取文件扩展名
     */
    @Nullable
    public static String getFileExtension(@NotNull Editor editor) {
        try {
            Document document = editor.getDocument();
            VirtualFile file = FileDocumentManager.getInstance().getFile(document);
            if (file != null) {
                return file.getExtension();
            }
        } catch (Exception ignored) {}
        return null;
    }

    // ==================== 上下文检测方法 ====================

    /**
     * 使用状态机扫描文本，返回指定偏移位置的上下文状态
     * [修复v2] 替代原来的简单引号计数方式，解决以下问题：
     * 1. 单引号在双引号字符串内（如 "It's"）导致误判
     * 2. 注释中的引号影响字符串检测
     * 3. 三引号字符串检测不正确（lastClose <= lastOpen 边界 bug）
     *
     * @param text 待扫描的文本
     * @param offset 目标偏移位置
     * @param extension 文件扩展名（用于判断注释风格），可为 null
     * @return 上下文状态常量（CTX_NORMAL / CTX_DOUBLE_QUOTE / ...）
     */
    private static int scanContextAt(String text, int offset, @Nullable String extension) {
        int state = CTX_NORMAL;

        for (int i = 0; i < offset; i++) {
            char c = text.charAt(i);

            switch (state) {
                case CTX_NORMAL: // 普通代码区域
                    // 检测 // 行注释
                    if (c == '/' && i + 1 < offset) {
                        char next = text.charAt(i + 1);
                        if (next == '/') {
                            state = CTX_LINE_COMMENT;
                            i++; // 跳过第二个 /
                            continue;
                        }
                        if (next == '*') {
                            state = CTX_BLOCK_COMMENT;
                            i++; // 跳过 *
                            continue;
                        }
                    }
                    // 检测 # 行注释（Python/Shell/YAML 等）
                    if (c == '#' && extension != null && isHashCommentFile(extension)) {
                        state = CTX_LINE_COMMENT;
                        continue;
                    }
                    // 检测 SQL -- 行注释
                    if (c == '-' && i + 1 < offset && text.charAt(i + 1) == '-'
                            && "sql".equalsIgnoreCase(extension)) {
                        state = CTX_LINE_COMMENT;
                        i++; // 跳过第二个 -
                        continue;
                    }
                    // 检测字符串开始
                    if (c == '"') {
                        if (i + 2 < offset && text.charAt(i + 1) == '"' && text.charAt(i + 2) == '"') {
                            state = CTX_TRIPLE_DOUBLE;
                            i += 2; // 跳过后两个 "
                        } else {
                            state = CTX_DOUBLE_QUOTE;
                        }
                    } else if (c == '\'') {
                        if (i + 2 < offset && text.charAt(i + 1) == '\'' && text.charAt(i + 2) == '\'') {
                            state = CTX_TRIPLE_SINGLE;
                            i += 2; // 跳过后两个 '
                        } else {
                            state = CTX_SINGLE_QUOTE;
                        }
                    } else if (c == '`') {
                        state = CTX_BACK_QUOTE;
                    }
                    break;

                case CTX_DOUBLE_QUOTE: // 双引号字符串内
                    if (c == '\\' && i + 1 < offset) {
                        i++; // 跳过转义字符
                    } else if (c == '"') {
                        state = CTX_NORMAL;
                    }
                    break;

                case CTX_SINGLE_QUOTE: // 单引号字符串内
                    if (c == '\\' && i + 1 < offset) {
                        i++; // 跳过转义字符
                    } else if (c == '\'') {
                        state = CTX_NORMAL;
                    }
                    break;

                case CTX_BACK_QUOTE: // 反引号字符串内
                    if (c == '\\' && i + 1 < offset) {
                        i++; // 跳过转义字符
                    } else if (c == '`') {
                        state = CTX_NORMAL;
                    }
                    break;

                case CTX_TRIPLE_DOUBLE: // 三引号双引号字符串内（Python/Kotlin/Java text block）
                    if (c == '\\' && i + 1 < offset) {
                        i++; // 跳过转义字符
                    } else if (c == '"' && i + 2 < offset
                            && text.charAt(i + 1) == '"' && text.charAt(i + 2) == '"') {
                        state = CTX_NORMAL;
                        i += 2; // 跳过后两个 "
                    }
                    break;

                case CTX_TRIPLE_SINGLE: // 三引号单引号字符串内（Python）
                    if (c == '\\' && i + 1 < offset) {
                        i++; // 跳过转义字符
                    } else if (c == '\'' && i + 2 < offset
                            && text.charAt(i + 1) == '\'' && text.charAt(i + 2) == '\'') {
                        state = CTX_NORMAL;
                        i += 2; // 跳过后两个 '
                    }
                    break;

                case CTX_LINE_COMMENT: // 行注释内
                    if (c == '\n') {
                        state = CTX_NORMAL;
                    }
                    break;

                case CTX_BLOCK_COMMENT: // 块注释内
                    if (c == '*' && i + 1 < offset && text.charAt(i + 1) == '/') {
                        state = CTX_NORMAL;
                        i++; // 跳过 /
                    }
                    break;
            }
        }

        return state;
    }

    /**
     * 检查是否在字符串内部
     * [修复v2] 使用状态机替代简单引号计数，解决：
     * 1. 单引号字符在双引号字符串内（如 "It's" ）导致误判
     * 2. 注释中的引号影响字符串检测
     * 3. 三引号字符串检测不正确
     */
    static boolean isInsideString(String text, int offset, @Nullable String extension) {
        if (offset <= 0 || offset > text.length()) return false;
        int state = scanContextAt(text, offset, extension);
        return state >= CTX_DOUBLE_QUOTE && state <= CTX_TRIPLE_SINGLE;
    }

    /**
     * 检查是否在单行注释内（支持多种注释风格）
     */
    static boolean isInsideLineComment(String text, int offset, String extension) {
        int lineStart = text.lastIndexOf('\n', offset - 1);
        if (lineStart < 0) lineStart = 0;
        else lineStart++;

        String linePrefix = text.substring(lineStart, Math.min(offset, text.length()));

        // Java/C/JS/Go 风格: //
        if (linePrefix.contains("//")) {
            int commentIdx = linePrefix.indexOf("//");
            if (commentIdx >= 0 && isNotInString(linePrefix, commentIdx)) {
                return true;
            }
        }

        // Python/Ruby/Shell/YAML/TOML/Properties 风格: #
        // [修复] 扩展 # 注释支持到 YAML/TOML/properties 等文件
        // [修复] 支持 # 不在行首的情况（如 Python 行中注释 x = 1  # comment）
        if (extension != null && isHashCommentFile(extension)) {
            int hashIdx = linePrefix.indexOf('#');
            // [修复] 检查 # 不在字符串内，且光标在 # 之后
            while (hashIdx >= 0) {
                if (isNotInString(linePrefix, hashIdx)) {
                    return true;
                }
                hashIdx = linePrefix.indexOf('#', hashIdx + 1);
            }
        }

        // SQL 风格: --
        if ("sql".equalsIgnoreCase(extension)) {
            if (linePrefix.contains("--")) {
                int commentIdx = linePrefix.indexOf("--");
                if (commentIdx >= 0 && isNotInString(linePrefix, commentIdx)) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * [修复] 支持 # 注释的文件类型，扩展到 YAML/TOML/properties 等
     */
    private static boolean isHashCommentFile(String extension) {
        return "py".equalsIgnoreCase(extension)
                || "pyw".equalsIgnoreCase(extension)
                || "pyi".equalsIgnoreCase(extension)
                || "pyx".equalsIgnoreCase(extension)
                || "pxd".equalsIgnoreCase(extension)
                || "pxi".equalsIgnoreCase(extension)
                || "rpy".equalsIgnoreCase(extension)
                || "gd".equalsIgnoreCase(extension)
                || "rb".equalsIgnoreCase(extension)
                || "sh".equalsIgnoreCase(extension)
                || "bash".equalsIgnoreCase(extension)
                || "zsh".equalsIgnoreCase(extension)
                || "yaml".equalsIgnoreCase(extension)
                || "yml".equalsIgnoreCase(extension)
                || "toml".equalsIgnoreCase(extension)
                || "ini".equalsIgnoreCase(extension)
                || "cfg".equalsIgnoreCase(extension)
                || "conf".equalsIgnoreCase(extension)
                || "properties".equalsIgnoreCase(extension);
    }

    /**
     * 简单判断注释符号不在字符串内
     * [修复v2] 使用互斥状态追踪，避免一种引号类型在另一种引号字符串内被误计数
     * 例如 "It's" 中的单引号不应影响双引号字符串的判断
     */
    private static boolean isNotInString(String line, int position) {
        boolean inDoubleQuote = false;
        boolean inSingleQuote = false;
        boolean inBackQuote = false;

        for (int i = 0; i < position; i++) {
            char c = line.charAt(i);
            if (c == '\\' && i + 1 < line.length()) {
                i++;
                continue;
            }
            if (c == '"' && !inSingleQuote && !inBackQuote) {
                inDoubleQuote = !inDoubleQuote;
            } else if (c == '\'' && !inDoubleQuote && !inBackQuote) {
                inSingleQuote = !inSingleQuote;
            } else if (c == '`' && !inDoubleQuote && !inSingleQuote) {
                inBackQuote = !inBackQuote;
            }
        }
        return !inDoubleQuote && !inSingleQuote && !inBackQuote;
    }

    /**
     * 检查是否在块注释内
     */
    static boolean isInsideBlockComment(String text, int offset) {
        int commentStart = text.lastIndexOf("/*", offset);
        int commentEnd = text.lastIndexOf("*/", offset);

        if (commentStart >= 0 && commentStart < offset) {
            if (commentEnd < commentStart || commentEnd > offset) {
                // 排除文档注释（/**），单独处理
                if (commentStart > 0 && text.charAt(commentStart - 1) == '*') {
                    return false; // 这是文档注释，由 isInsideDocComment 处理
                }
                // 排除 /* 在字符串内的情况
                if (isNotInStringBefore(text, commentStart)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 检查是否在文档注释内
     */
    static boolean isInsideDocComment(String text, int offset) {
        int docStart = text.lastIndexOf("/**", offset);
        int docEnd = text.lastIndexOf("*/", offset);

        if (docStart >= 0 && docStart < offset) {
            if (docEnd < docStart || docEnd > offset) {
                if (isNotInStringBefore(text, docStart)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 检查指定位置之前不在字符串内
     * [修复v2] 使用状态机替代简单引号计数，同时跳过注释区域
     * 解决：1. 一种引号在另一种引号字符串内被误计数
     *       2. 注释中的引号影响判断
     */
    private static boolean isNotInStringBefore(String text, int position) {
        int state = scanContextAt(text, position, null);
        // 只有在普通代码区域或注释区域内，才认为不在字符串内
        return state == CTX_NORMAL || state == CTX_LINE_COMMENT || state == CTX_BLOCK_COMMENT;
    }

    /**
     * 检查是否在模板字符串或正则表达式中
     */
    static boolean isInsideTemplateOrRegex(String text, int offset) {
        // 检查是否在模板字符串的 ${} 内
        for (int i = offset - 1; i >= Math.max(0, offset - 200); i--) {
            char c = text.charAt(i);
            if (c == '$' && i + 1 < text.length() && text.charAt(i + 1) == '{') {
                // 找到 ${ , 检查是否有对应的 }
                int braceEnd = text.indexOf('}', i + 2);
                if (braceEnd >= offset) {
                    return true;
                }
            }
            if (c == '\n') break;
        }

        // 检查是否在正则表达式标志附近
        int lineStart = text.lastIndexOf('\n', offset - 1);
        if (lineStart < 0) lineStart = 0;
        else lineStart++;

        int searchLen = Math.min(offset - lineStart, 200);
        if (searchLen > 0) {
            String lineContent = text.substring(lineStart, lineStart + searchLen);
            if (lineContent.contains("Pattern.compile")
                    || lineContent.contains("Regex(")
                    || lineContent.contains("matches(")
                    || lineContent.contains("replaceAll(")
                    || lineContent.contains("re.compile")
                    || lineContent.contains("re.match")) {
                return true;
            }
        }

        return false;
    }

    /**
     * 匹配自定义正则规则
     */
    @Nullable
    private static String matchCustomRules(String text, int offset, Settings settings) {
        String rulesJson = settings.getCustomRegexRules();
        if (rulesJson == null || rulesJson.trim().isEmpty()) {
            return null;
        }

        try {
            // 简单解析规则：格式为 "规则名称:正则表达式"，每行一条
            String[] rules = rulesJson.split("\n");
            int lineStart = text.lastIndexOf('\n', offset - 1);
            if (lineStart < 0) lineStart = 0;
            else lineStart++;

            String lineContent = text.substring(lineStart, Math.min(offset, text.length()));

            for (String rule : rules) {
                rule = rule.trim();
                if (rule.isEmpty() || rule.startsWith("#")) continue;

                String[] parts = rule.split(":", 2);
                if (parts.length == 2) {
                    String ruleName = parts[0].trim();
                    String regex = parts[1].trim();
                    try {
                        // [优化] 使用缓存的 Pattern，避免每次调用都重新编译
                        Pattern pattern = patternCache.computeIfAbsent(regex, r -> {
                            if (patternCache.size() >= MAX_PATTERN_CACHE_SIZE) {
                                patternCache.clear();
                            }
                            return Pattern.compile(r);
                        });
                        Matcher matcher = pattern.matcher(lineContent);
                        if (matcher.find()) {
                            return ruleName;
                        }
                    } catch (Exception e) {
                        LOG.warn("自定义正则规则无效: " + rule + " - " + e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            LOG.warn("解析自定义规则失败: " + e.getMessage());
        }
        return null;
    }
}
