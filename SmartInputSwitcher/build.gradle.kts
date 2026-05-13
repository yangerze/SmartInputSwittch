plugins {
    id("java")
    id("org.jetbrains.intellij") version "1.17.4"
}

group = "com.smartinput"
version = "2.1.0"

repositories {
    mavenCentral()
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

intellij {
    pluginName.set("SmartInputSwitcher")
    version.set("2023.2.8")
    type.set("IC")
    plugins.set(listOf())
}

// ==================== 关键修复：将 JNA 依赖打入插件包 ====================
tasks {
    patchPluginXml {
        sinceBuild.set("232")
        untilBuild.set("251.1")
        pluginDescription.set("""
            Smart Input Switcher is an intelligent input method switching plugin for IntelliJ IDEA.
            It automatically switches between Chinese and English input methods based on your code context,
            significantly improving your coding efficiency.

            <p><b>Key Features:</b></p>
            <ul>
                <li>Auto-switch input method based on code context (code area→English, comments/strings→Chinese)</li>
                <li>Cursor decorator indicator: shows a small icon near the cursor to display current input method status</li>
                <li>Supports Vim NORMAL mode auto-switch to English</li>
                <li>Configurable regex matching rules to identify cursor scenarios</li>
                <li>Auto-replace Chinese punctuation with English punctuation in Markdown</li>
                <li>Status bar shows input method switching details</li>
                <li>Supports multiple Windows input methods: Microsoft Pinyin, Sogou, WeChat, Baidu</li>
            </ul>
        """.trimIndent())
        changeNotes.set("""
            <ul>
                <li>2.1.1 - 修复 JNA 依赖未打入插件导致输入法切换无效的问题</li>
                <li>2.1.0 - 新增光标颜色实际切换功能、输入法状态实时监控（手动切换也能识别）、焦点监听自动切换</li>
                <li>2.0.0 - 全面重构，新增光标装饰器、符号替换、Vim模式支持、状态栏组件、自定义正则规则</li>
                <li>1.0.0 - 初始版本发布</li>
            </ul>
        """.trimIndent())
    }

    buildSearchableOptions {
        enabled = false
    }

    /*named("verifyPlugin") {
        enabled = false
    }*/

    // [修复] 不再将 JNA 解压重打入插件 jar
    // 原因：JNA 的原生库 (jnidispatch.dll) 依赖 JAR 内部结构来提取，
    //       解压重打包会破坏 ClassLoader 资源定位，导致 UnsatisfiedLinkError。
    // 改用 buildPlugin 标准分发，JNA 会作为独立 jar 放入 lib/ 目录。
    jar {
        // 保持空实现，不手动合并 JNA
    }

    wrapper {
        gradleVersion = "8.5"
    }
}

dependencies {
    implementation("net.java.dev.jna:jna:5.14.0")
    implementation("net.java.dev.jna:jna-platform:5.14.0")
}
