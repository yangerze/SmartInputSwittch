package com.smartinput.switcher;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.*;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.util.xmlb.XmlSerializerUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 插件设置配置类
 * 使用 @State 注解支持持久化存储
 */
@State(
    name = "SmartInputSwitcherSettings",
    storages = @Storage("smartInputSwitcher.xml")
)
@Service(Service.Level.APP)
public final class Settings implements PersistentStateComponent<Settings> {

    private static final Logger LOG = Logger.getInstance(Settings.class);

    // ==================== 基本设置 ====================

    /** 启用/禁用插件（全局开关） */
    private boolean enabled = true;

    /** 启用自动切换输入法 */
    private boolean autoSwitchEnabled = true;

    // ==================== 光标装饰器 ====================

    /** 光标装饰器指示：在光标附近显示小图标指示当前输入法状态 */
    private boolean showCursorDecorator = true;

    /** 中文指示器文本 */
    private String chineseIndicatorText = "中";

    /** 英文指示器文本 */
    private String englishIndicatorText = "EN";

    // ==================== 光标颜色（传统方式） ====================

    /** 显示光标颜色指示器 */
    private boolean showCursorColor = false;

    /** 英文光标颜色 RGB */
    private int englishCursorColorR = 0;
    private int englishCursorColorG = 200;
    private int englishCursorColorB = 255;

    /** 中文光标颜色 RGB */
    private int chineseCursorColorR = 255;
    private int chineseCursorColorG = 150;
    private int chineseCursorColorB = 50;

    // ==================== 状态栏设置 ====================

    /** 状态栏显示输入法切换详情 */
    private boolean showSwitchDetailsInStatusBar = true;

    // ==================== 切换规则 ====================

    /** 字符串中使用英文 */
    private boolean englishInStrings = false;

    /** 注释中使用英文 */
    private boolean englishInComments = false;

    // ==================== 符号替换 ====================

    /** 启用中文符号自动替换 */
    private boolean enableSymbolReplacement = true;

    // ==================== Vim 模式 ====================

    /** 启用 Vim 模式支持 */
    private boolean enableVimModeSupport = true;

    // ==================== Windows 输入法 ====================

    /** Windows 输入法类型 */
    private String inputMethodType = "AUTO_DETECT";

    // ==================== 自定义规则 ====================

    /** 自定义正则规则（每行一条，格式: 规则名称:正则表达式） */
    private String customRegexRules = "";

    // ==================== 其他设置 ====================

    /** 焦点丢失时重置输入法 */
    private boolean resetOnFocusLost = false;

    /** 自动切换延迟（毫秒） */
    private int switchDelayMs = 50;

    public Settings() {
    }

    @NotNull
    public static Settings getInstance() {
        return ApplicationManager.getApplication().getService(Settings.class);
    }

    // ==================== PersistentStateComponent 实现 ====================

    @Nullable
    @Override
    public Settings getState() {
        return this;
    }

    @Override
    public void loadState(@NotNull Settings state) {
        XmlSerializerUtil.copyBean(state, this);
    }

    // ==================== Getter 和 Setter ====================

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { this.enabled = v; }

    public boolean isAutoSwitchEnabled() { return autoSwitchEnabled; }
    public void setAutoSwitchEnabled(boolean v) { this.autoSwitchEnabled = v; }

    public boolean isShowCursorDecorator() { return showCursorDecorator; }
    public void setShowCursorDecorator(boolean v) { this.showCursorDecorator = v; }

    public String getChineseIndicatorText() { return chineseIndicatorText; }
    public void setChineseIndicatorText(String v) { this.chineseIndicatorText = v; }

    public String getEnglishIndicatorText() { return englishIndicatorText; }
    public void setEnglishIndicatorText(String v) { this.englishIndicatorText = v; }

    public boolean isShowCursorColor() { return showCursorColor; }
    public void setShowCursorColor(boolean v) { this.showCursorColor = v; }

    public int getEnglishCursorColorR() { return englishCursorColorR; }
    public void setEnglishCursorColorR(int v) { this.englishCursorColorR = v; }

    public int getEnglishCursorColorG() { return englishCursorColorG; }
    public void setEnglishCursorColorG(int v) { this.englishCursorColorG = v; }

    public int getEnglishCursorColorB() { return englishCursorColorB; }
    public void setEnglishCursorColorB(int v) { this.englishCursorColorB = v; }

    public int getChineseCursorColorR() { return chineseCursorColorR; }
    public void setChineseCursorColorR(int v) { this.chineseCursorColorR = v; }

    public int getChineseCursorColorG() { return chineseCursorColorG; }
    public void setChineseCursorColorG(int v) { this.chineseCursorColorG = v; }

    public int getChineseCursorColorB() { return chineseCursorColorB; }
    public void setChineseCursorColorB(int v) { this.chineseCursorColorB = v; }

    public boolean isShowSwitchDetailsInStatusBar() { return showSwitchDetailsInStatusBar; }
    public void setShowSwitchDetailsInStatusBar(boolean v) { this.showSwitchDetailsInStatusBar = v; }

    public boolean isEnglishInStrings() { return englishInStrings; }
    public void setEnglishInStrings(boolean v) { this.englishInStrings = v; }

    public boolean isEnglishInComments() { return englishInComments; }
    public void setEnglishInComments(boolean v) { this.englishInComments = v; }

    public boolean isEnableSymbolReplacement() { return enableSymbolReplacement; }
    public void setEnableSymbolReplacement(boolean v) { this.enableSymbolReplacement = v; }

    public boolean isEnableVimModeSupport() { return enableVimModeSupport; }
    public void setEnableVimModeSupport(boolean v) { this.enableVimModeSupport = v; }

    public String getInputMethodType() { return inputMethodType; }
    public void setInputMethodType(String v) { this.inputMethodType = v; }

    public String getCustomRegexRules() { return customRegexRules; }
    public void setCustomRegexRules(String v) { this.customRegexRules = v; }

    public boolean isResetOnFocusLost() { return resetOnFocusLost; }
    public void setResetOnFocusLost(boolean v) { this.resetOnFocusLost = v; }

    public int getSwitchDelayMs() { return switchDelayMs; }
    public void setSwitchDelayMs(int v) { this.switchDelayMs = v; }

    // ==================== 便捷方法 ====================

    /**
     * 获取英文光标颜色
     */
    public java.awt.Color getEnglishCursorColor() {
        return new java.awt.Color(englishCursorColorR, englishCursorColorG, englishCursorColorB);
    }

    /**
     * 获取中文光标颜色
     */
    public java.awt.Color getChineseCursorColor() {
        return new java.awt.Color(chineseCursorColorR, chineseCursorColorG, chineseCursorColorB);
    }

    /**
     * 获取 WindowsInputMethod 枚举
     */
    public InputMethodManager.WindowsInputMethod getWindowsInputMethod() {
        try {
            return InputMethodManager.WindowsInputMethod.valueOf(inputMethodType);
        } catch (Exception e) {
            return InputMethodManager.WindowsInputMethod.AUTO_DETECT;
        }
    }

    /**
     * 重置为默认设置
     */
    public void resetToDefaults() {
        enabled = true;
        autoSwitchEnabled = true;
        showCursorDecorator = true;
        chineseIndicatorText = "中";
        englishIndicatorText = "EN";
        showCursorColor = false;
        englishCursorColorR = 0;
        englishCursorColorG = 200;
        englishCursorColorB = 255;
        chineseCursorColorR = 255;
        chineseCursorColorG = 150;
        chineseCursorColorB = 50;
        showSwitchDetailsInStatusBar = true;
        englishInStrings = false;
        englishInComments = false;
        enableSymbolReplacement = true;
        enableVimModeSupport = true;
        inputMethodType = "AUTO_DETECT";
        customRegexRules = "";
        resetOnFocusLost = false;
        switchDelayMs = 50;
        LOG.info("设置已重置为默认值");
    }
}
