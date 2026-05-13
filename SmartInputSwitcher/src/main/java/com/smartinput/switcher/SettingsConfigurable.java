package com.smartinput.switcher;

import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurationException;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;

/**
 * 设置界面配置类
 */
public class SettingsConfigurable implements Configurable {

    private SettingsPanel settingsPanel;

    @Nls(capitalization = Nls.Capitalization.Title)
    @Override
    public String getDisplayName() {
        return "Smart Input Switcher";
    }

    @Nullable
    @Override
    public String getHelpTopic() {
        return "SmartInputSwitcher.settings";
    }

    @Nullable
    @Override
    public JComponent createComponent() {
        if (settingsPanel == null) {
            settingsPanel = new SettingsPanel();
        }
        return settingsPanel.getMainPanel();
    }

    @Override
    public boolean isModified() {
        return settingsPanel != null && settingsPanel.isModified();
    }

    @Override
    public void apply() throws ConfigurationException {
        if (settingsPanel != null) {
            settingsPanel.apply();
        }
    }

    @Override
    public void reset() {
        if (settingsPanel != null) {
            settingsPanel.reset();
        }
    }

    @Override
    public void disposeUIResources() {
        settingsPanel = null;
    }

    /**
     * 设置面板
     */
    private static class SettingsPanel {

        private JPanel mainPanel;

        // 常规设置
        private JCheckBox enabledCheckBox;
        private JCheckBox autoSwitchCheckBox;
        private JCheckBox showCursorDecoratorCheckBox;
        private JCheckBox showSwitchDetailsCheckBox;
        private JCheckBox resetOnFocusLostCheckBox;

        // 切换规则
        private JCheckBox englishInStringsCheckBox;
        private JCheckBox englishInCommentsCheckBox;

        // 符号替换
        private JCheckBox enableSymbolReplacementCheckBox;

        // Vim 模式
        private JCheckBox enableVimModeSupportCheckBox;

        // Windows 输入法选择
        private JComboBox<String> inputMethodTypeCombo;

        // 自定义规则
        private JTextArea customRegexRulesArea;

        // 光标颜色
        private JCheckBox showCursorColorCheckBox;

        // 延迟
        private JSpinner switchDelaySpinner;

        private final Settings settings;

        public SettingsPanel() {
            settings = Settings.getInstance();
            createUI();
            reset();
        }

        private void createUI() {
            mainPanel = new JPanel();
            mainPanel.setLayout(new BoxLayout(mainPanel, BoxLayout.Y_AXIS));
            mainPanel.setBorder(BorderFactory.createEmptyBorder(15, 15, 15, 15));

            mainPanel.add(createSection("常规设置", createGeneralPanel()));
            mainPanel.add(Box.createVerticalStrut(10));
            mainPanel.add(createSection("切换规则", createRulesPanel()));
            mainPanel.add(Box.createVerticalStrut(10));
            mainPanel.add(createSection("符号替换", createSymbolPanel()));
            mainPanel.add(Box.createVerticalStrut(10));
            mainPanel.add(createSection("Vim 模式", createVimPanel()));
            mainPanel.add(Box.createVerticalStrut(10));
            mainPanel.add(createSection("Windows 输入法", createInputMethodPanel()));
            mainPanel.add(Box.createVerticalStrut(10));
            mainPanel.add(createSection("自定义正则规则", createCustomRulesPanel()));
            mainPanel.add(Box.createVerticalStrut(10));
            mainPanel.add(createSection("光标颜色设置（传统方式，可能有延迟）", createColorPanel()));
            mainPanel.add(Box.createVerticalStrut(10));
            mainPanel.add(createInfoPanel());
        }

        private JPanel createSection(String title, JPanel content) {
            JPanel section = new JPanel();
            section.setLayout(new BoxLayout(section, BoxLayout.Y_AXIS));
            section.setBorder(BorderFactory.createTitledBorder(title));
            section.setAlignmentX(Component.LEFT_ALIGNMENT);
            section.add(content);
            return section;
        }

        private JPanel createGeneralPanel() {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

            enabledCheckBox = new JCheckBox("启用自动切换输入法（全局开关）");
            panel.add(enabledCheckBox);

            autoSwitchCheckBox = new JCheckBox("启用自动切换输入法");
            panel.add(autoSwitchCheckBox);

            showCursorDecoratorCheckBox = new JCheckBox("光标装饰器指示：在光标附近显示小图标指示当前输入法状态（推荐开启）");
            panel.add(showCursorDecoratorCheckBox);

            showSwitchDetailsCheckBox = new JCheckBox("状态栏显示输入法切换详情");
            panel.add(showSwitchDetailsCheckBox);

            resetOnFocusLostCheckBox = new JCheckBox("编辑器失去焦点时重置为英文输入法");
            panel.add(resetOnFocusLostCheckBox);

            JPanel delayPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
            delayPanel.add(new JLabel("自动切换延迟（毫秒）:"));
            switchDelaySpinner = new JSpinner(new SpinnerNumberModel(50, 0, 500, 10));
            delayPanel.add(switchDelaySpinner);
            panel.add(delayPanel);

            return panel;
        }

        private JPanel createRulesPanel() {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

            JLabel desc = new JLabel("在以下位置使用英文输入法（不勾选则使用中文）:");
            panel.add(desc);

            englishInStringsCheckBox = new JCheckBox("在字符串内部（\"...\"、'...'、`...`）使用英文");
            panel.add(englishInStringsCheckBox);

            englishInCommentsCheckBox = new JCheckBox("在代码注释中（//...、/*...*/、/**...*/、#...、--...）使用英文");
            panel.add(englishInCommentsCheckBox);

            return panel;
        }

        private JPanel createSymbolPanel() {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

            enableSymbolReplacementCheckBox = new JCheckBox("启用中文符号自动替换为英文符号（如 【→[、】→] 等）");
            panel.add(enableSymbolReplacementCheckBox);

            JLabel desc = new JLabel("  替换仅在代码区域生效，注释和字符串中不替换");
            desc.setFont(desc.getFont().deriveFont(Font.PLAIN, 11f));
            panel.add(desc);

            return panel;
        }

        private JPanel createVimPanel() {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

            enableVimModeSupportCheckBox = new JCheckBox("支持 Vim NORMAL 模式自动切换为英文输入法");
            panel.add(enableVimModeSupportCheckBox);

            JLabel desc = new JLabel("  需要安装 IdeaVim 插件。NORMAL/COMMAND 模式强制英文，INSERT 模式恢复自动判断");
            desc.setFont(desc.getFont().deriveFont(Font.PLAIN, 11f));
            panel.add(desc);

            return panel;
        }

        private JPanel createInputMethodPanel() {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

            JPanel comboPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
            comboPanel.add(new JLabel("选择您正在使用的输入法:"));
            InputMethodManager.WindowsInputMethod[] methods = InputMethodManager.WindowsInputMethod.values();
            String[] methodNames = new String[methods.length];
            for (int i = 0; i < methods.length; i++) {
                methodNames[i] = methods[i].getDisplayName();
            }
            inputMethodTypeCombo = new JComboBox<>(methodNames);
            comboPanel.add(inputMethodTypeCombo);
            panel.add(comboPanel);

            JLabel desc = new JLabel("  正常情况会自动识别，如切换不准确请手动选择");
            desc.setFont(desc.getFont().deriveFont(Font.PLAIN, 11f));
            panel.add(desc);

            return panel;
        }

        private JPanel createCustomRulesPanel() {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

            JLabel desc = new JLabel("每行一条规则，格式: 规则名称:正则表达式");
            panel.add(desc);

            JLabel desc2 = new JLabel("匹配当前行的正则表达式时，将切换到中文输入法");
            desc2.setFont(desc2.getFont().deriveFont(Font.PLAIN, 11f));
            panel.add(desc2);

            customRegexRulesArea = new JTextArea(5, 40);
            customRegexRulesArea.setFont(new Font("Monospaced", Font.PLAIN, 12));
            JScrollPane scrollPane = new JScrollPane(customRegexRulesArea);
            panel.add(scrollPane);

            return panel;
        }

        private JPanel createColorPanel() {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

            showCursorColorCheckBox = new JCheckBox("启用光标颜色指示（传统方式，可能有延迟和闪烁）");
            panel.add(showCursorColorCheckBox);

            // 英文光标颜色
            JPanel enPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
            JLabel enPreview = new JLabel("    EN 青色    ");
            enPreview.setOpaque(true);
            enPreview.setBackground(new Color(0, 200, 255));
            enPreview.setForeground(Color.WHITE);
            enPreview.setBorder(BorderFactory.createLineBorder(Color.GRAY));
            enPanel.add(new JLabel("英文: "));
            enPanel.add(enPreview);
            enPanel.add(new JLabel("(0, 200, 255)"));
            panel.add(enPanel);

            // 中文光标颜色
            JPanel cnPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
            JLabel cnPreview = new JLabel("    中 橙色    ");
            cnPreview.setOpaque(true);
            cnPreview.setBackground(new Color(255, 150, 50));
            cnPreview.setForeground(Color.WHITE);
            cnPreview.setBorder(BorderFactory.createLineBorder(Color.GRAY));
            cnPanel.add(new JLabel("中文: "));
            cnPanel.add(cnPreview);
            cnPanel.add(new JLabel("(255, 150, 50)"));
            panel.add(cnPanel);

            return panel;
        }

        private JPanel createInfoPanel() {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            panel.setBorder(BorderFactory.createTitledBorder("使用说明"));

            String info = "<html><body>" +
                    "<p><b>功能说明：</b></p>" +
                    "<ul>" +
                    "<li>根据代码上下文自动切换中英文输入法</li>" +
                    "<li>支持代码、注释、字符串等不同场景的智能识别</li>" +
                    "<li>光标装饰器指示当前输入法状态</li>" +
                    "<li>支持 Vim NORMAL 模式切换英文</li>" +
                    "<li>可配置正则匹配规则识别场景</li>" +
                    "<li>中文符号自动替换为英文符号</li>" +
                    "<li>状态栏显示切换详情，点击可打开菜单</li>" +
                    "</ul>" +
                    "<p><b>支持的文件类型：</b></p>" +
                    "<ul>" +
                    "<li>代码: .js, .java, .kt, .groovy, .php, .cpp, .c, .cc</li>" +
                    "<li>Python: .py, .gd, .pyw, .pyi, .pyx, .pxd, .pxi, .rpy</li>" +
                    "<li>HTML/XML: .html, .htm, .xml, .xhtml, .jsp, .asp, .aspx, .vue</li>" +
                    "<li>SQL: .sql（支持 -- 和 /* */）</li>" +
                    "<li>Markdown: .md（支持中文符号替换）</li>" +
                    "</ul>" +
                    "<p><b>快捷键：</b> Ctrl+Shift+K 手动切换输入法</p>" +
                    "</body></html>";

            JLabel infoLabel = new JLabel(info);
            infoLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.add(infoLabel);

            return panel;
        }

        public JPanel getMainPanel() {
            return mainPanel;
        }

        public boolean isModified() {
            if (settings == null) return false;
            return settings.isEnabled() != enabledCheckBox.isSelected()
                    || settings.isAutoSwitchEnabled() != autoSwitchCheckBox.isSelected()
                    || settings.isShowCursorDecorator() != showCursorDecoratorCheckBox.isSelected()
                    || settings.isShowSwitchDetailsInStatusBar() != showSwitchDetailsCheckBox.isSelected()
                    || settings.isEnglishInStrings() != englishInStringsCheckBox.isSelected()
                    || settings.isEnglishInComments() != englishInCommentsCheckBox.isSelected()
                    || settings.isEnableSymbolReplacement() != enableSymbolReplacementCheckBox.isSelected()
                    || settings.isEnableVimModeSupport() != enableVimModeSupportCheckBox.isSelected()
                    || !getSelectedInputMethod().name().equals(settings.getInputMethodType())
                    || !customRegexRulesArea.getText().equals(settings.getCustomRegexRules() != null ? settings.getCustomRegexRules() : "")
                    || settings.isShowCursorColor() != showCursorColorCheckBox.isSelected()
                    || settings.isResetOnFocusLost() != resetOnFocusLostCheckBox.isSelected()
                    || settings.getSwitchDelayMs() != (Integer) switchDelaySpinner.getValue();
        }

        public void apply() {
            if (settings == null) return;

            settings.setEnabled(enabledCheckBox.isSelected());
            settings.setAutoSwitchEnabled(autoSwitchCheckBox.isSelected());
            settings.setShowCursorDecorator(showCursorDecoratorCheckBox.isSelected());
            settings.setShowSwitchDetailsInStatusBar(showSwitchDetailsCheckBox.isSelected());
            settings.setEnglishInStrings(englishInStringsCheckBox.isSelected());
            settings.setEnglishInComments(englishInCommentsCheckBox.isSelected());
            settings.setEnableSymbolReplacement(enableSymbolReplacementCheckBox.isSelected());
            settings.setEnableVimModeSupport(enableVimModeSupportCheckBox.isSelected());
            settings.setInputMethodType(getSelectedInputMethod().name());
            settings.setCustomRegexRules(customRegexRulesArea.getText());
            settings.setShowCursorColor(showCursorColorCheckBox.isSelected());
            settings.setResetOnFocusLost(resetOnFocusLostCheckBox.isSelected());
            settings.setSwitchDelayMs((Integer) switchDelaySpinner.getValue());

            // 更新输入法类型
            InputMethodManager.getInstance().setWindowsInputMethod(getSelectedInputMethod());
        }

        public void reset() {
            if (settings == null) return;

            enabledCheckBox.setSelected(settings.isEnabled());
            autoSwitchCheckBox.setSelected(settings.isAutoSwitchEnabled());
            showCursorDecoratorCheckBox.setSelected(settings.isShowCursorDecorator());
            showSwitchDetailsCheckBox.setSelected(settings.isShowSwitchDetailsInStatusBar());
            englishInStringsCheckBox.setSelected(settings.isEnglishInStrings());
            englishInCommentsCheckBox.setSelected(settings.isEnglishInComments());
            enableSymbolReplacementCheckBox.setSelected(settings.isEnableSymbolReplacement());
            enableVimModeSupportCheckBox.setSelected(settings.isEnableVimModeSupport());
            inputMethodTypeCombo.setSelectedIndex(getInputMethodIndex(settings.getInputMethodType()));
            customRegexRulesArea.setText(settings.getCustomRegexRules() != null ? settings.getCustomRegexRules() : "");
            showCursorColorCheckBox.setSelected(settings.isShowCursorColor());
            resetOnFocusLostCheckBox.setSelected(settings.isResetOnFocusLost());
            switchDelaySpinner.setValue(settings.getSwitchDelayMs());
        }

        private InputMethodManager.WindowsInputMethod getSelectedInputMethod() {
            int idx = inputMethodTypeCombo.getSelectedIndex();
            InputMethodManager.WindowsInputMethod[] methods = InputMethodManager.WindowsInputMethod.values();
            if (idx >= 0 && idx < methods.length) {
                return methods[idx];
            }
            return InputMethodManager.WindowsInputMethod.AUTO_DETECT;
        }

        private int getInputMethodIndex(String typeName) {
            InputMethodManager.WindowsInputMethod[] methods = InputMethodManager.WindowsInputMethod.values();
            for (int i = 0; i < methods.length; i++) {
                if (methods[i].name().equals(typeName)) return i;
            }
            return 0;
        }
    }
}
