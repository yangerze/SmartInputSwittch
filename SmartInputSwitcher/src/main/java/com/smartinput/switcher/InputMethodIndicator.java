package com.smartinput.switcher;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.util.Disposer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * 光标装饰器指示器
 * 在光标附近显示小图标指示当前输入法状态
 * 使用反射 + 动态代理兼容不同版本的 IntelliJ Inlay API
 */
public class InputMethodIndicator {

    private static final Logger LOG = Logger.getInstance(InputMethodIndicator.class);

    private static final Color CHINESE_BG = new Color(255, 150, 50);
    private static final Color ENGLISH_BG = new Color(0, 200, 255);
    private static final Color TEXT_COLOR = Color.WHITE;

    /** 缓存渲染器接口类 */
    private static volatile Class<?> rendererInterfaceClass = null;
    /** 缓存渲染器接口是否已检测 */
    private static volatile boolean rendererClassResolved = false;

    private final Editor editor;
    private Object currentInlay;
    private volatile boolean currentIsChinese;

    // [修复] 追踪所有创建的 Inlay，防止孤儿元素导致空格累积
    private final List<Object> allInlays = new ArrayList<>();

    public InputMethodIndicator(@NotNull Editor editor) {
        this.editor = editor;
    }

    /**
     * 更新指示器状态
     */
    public void update(boolean isChinese, @Nullable String reason) {
        if (editor.isDisposed()) {
            return;
        }

        this.currentIsChinese = isChinese;

        try {
            // [修复] 先移除所有旧的 Inlay，防止空格累积
            removeAllInlays();

            Settings settings = Settings.getInstance();
            if (!settings.isShowCursorDecorator()) {
                return;
            }

            String text = isChinese ? settings.getChineseIndicatorText() : settings.getEnglishIndicatorText();

            int offset = editor.getCaretModel().getOffset();
            int maxOffset = editor.getDocument().getTextLength();
            if (offset > maxOffset) {
                offset = maxOffset;
            }

            Object newInlay = addInlaySafe(offset, text, isChinese);
            if (newInlay != null) {
                currentInlay = newInlay;
                synchronized (allInlays) {
                    allInlays.add(newInlay);
                }
            }
        } catch (Exception e) {
            LOG.warn("更新指示器失败: " + e.getMessage());
        }
    }

    /**
     * 安全添加 Inlay 元素，自动适配不同版本 API
     */
    private Object addInlaySafe(int offset, String text, boolean isChinese) {
        try {
            Class<?> rendererClass = resolveRendererClass();
            if (rendererClass == null) {
                LOG.debug("找不到 Inlay 渲染器接口");
                return null;
            }

            Object renderer = Proxy.newProxyInstance(
                    InputMethodIndicator.class.getClassLoader(),
                    new Class[]{rendererClass},
                    new RendererInvocationHandler(text, isChinese)
            );

            Object inlayModel = editor.getInlayModel();

            // 尝试通过反射调用 addInlineElement
            for (Method method : inlayModel.getClass().getMethods()) {
                if ("addBlockElement".equals(method.getName())) {
                    Class<?>[] paramTypes = method.getParameterTypes();
                    if (paramTypes.length == 3
                            && paramTypes[0] == int.class
                            && paramTypes[1] == boolean.class
                            && paramTypes[2].isInstance(renderer)) {
                        return method.invoke(inlayModel, offset, true, renderer);
                    }
                    // 参数类型匹配但渲染器接口不同，尝试用 Object 接受
                    if (paramTypes.length == 3
                            && paramTypes[0] == int.class
                            && paramTypes[1] == boolean.class) {
                        try {
                            return method.invoke(inlayModel, offset, true, renderer);
                        } catch (Exception ignored) {}
                    }
                }
            }

            LOG.debug("无法找到匹配的 addBlockElement 方法");
        } catch (Exception e) {
            LOG.debug("添加 inlay 失败: " + e.getMessage());
        }
        return null;
    }

    /**
     * 解析渲染器接口类
     */
    private static Class<?> resolveRendererClass() {
        if (rendererClassResolved) {
            return rendererInterfaceClass;
        }

        synchronized (InputMethodIndicator.class) {
            if (rendererClassResolved) {
                return rendererInterfaceClass;
            }

            // 依次尝试不同版本的渲染器接口
            String[] classNames = {
                    "com.intellij.openapi.editor.InlineElementRenderer",
                    "com.intellij.openapi.editor.EditorCustomElementRenderer"
            };

            for (String className : classNames) {
                try {
                    rendererInterfaceClass = Class.forName(className);
                    LOG.info("Inlay 渲染器接口: " + className);
                    break;
                } catch (ClassNotFoundException ignored) {}
            }

            if (rendererInterfaceClass == null) {
                LOG.warn("未找到任何 Inlay 渲染器接口类");
            }

            rendererClassResolved = true;
            return rendererInterfaceClass;
        }
    }

    /**
     * [修复] 移除所有 Inlay 元素，确保没有孤儿元素导致空格累积
     */
    private void removeAllInlays() {
        synchronized (allInlays) {
            for (Object inlay : allInlays) {
                tryRemoveInlay(inlay);
            }
            allInlays.clear();
        }
        currentInlay = null;
    }

    /**
     * [修复] 尝试移除单个 Inlay，使用多种策略确保移除成功
     */
    private void tryRemoveInlay(Object inlay) {
        if (inlay == null) return;

        try {
            // 策略1：尝试通过 InlayModel.removeInlineElement 移除（最可靠）
            try {
                Object inlayModel = editor.getInlayModel();
                for (Method m : inlayModel.getClass().getMethods()) {
                    if ("removeInlineElement".equals(m.getName())) {
                        m.invoke(inlayModel, inlay);
                        return;
                    }
                }
            } catch (Exception ignored) {}

            // 策略2：尝试 Disposer.dispose
            try {
                if (inlay instanceof Disposable) {
                    Disposer.dispose((Disposable) inlay);
                    return;
                }
            } catch (Exception ignored) {}

            // 策略3：尝试反射调用 dispose 方法
            try {
                Method disposeMethod = inlay.getClass().getMethod("dispose");
                disposeMethod.invoke(inlay);
            } catch (Exception ignored) {}

        } catch (Exception e) {
            LOG.debug("移除 inlay 失败: " + e.getMessage());
        }
    }

    /**
     * 获取当前是否为中文状态
     */
    public boolean isChinese() {
        return currentIsChinese;
    }

    /**
     * 释放资源
     */
    public void dispose() {
        removeAllInlays();
    }

    // ==================== 动态代理渲染器 ====================

    /**
     * 渲染器调用处理器
     * 通过动态代理实现，不依赖编译时的特定接口
     */
    private class RendererInvocationHandler implements InvocationHandler {

        private final String text;
        private final boolean isChinese;

        RendererInvocationHandler(String text, boolean isChinese) {
            this.text = text;
            this.isChinese = isChinese;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();

            if ("calcWidthInPixels".equals(name)) {
                return calcWidth(args);
            }

            if ("paint".equals(name)) {
                paint(args);
                return null;
            }

            // toString / equals / hashCode 等默认方法
            if ("toString".equals(name)) {
                return "IndicatorRenderer{text=" + text + ", isChinese=" + isChinese + "}";
            }
            if ("hashCode".equals(name)) {
                return System.identityHashCode(proxy);
            }
            if ("equals".equals(name)) {
                return proxy == args[0];
            }

            return null;
        }

        private int calcWidth(Object[] args) {
            try {
                Object inlay = args[0];
                Editor ed = getEditorFromInlay(inlay);
                if (ed == null) {
                    return 26;
                }

                Font font = ed.getColorsScheme().getFont(
                        com.intellij.openapi.editor.colors.EditorFontType.PLAIN);
                Font smallFont = font.deriveFont(Math.max(font.getSize2D() - 2f, 9f));
                FontMetrics fm = ed.getContentComponent().getFontMetrics(smallFont);
                return fm.stringWidth(text) + 8;
            } catch (Exception e) {
                return 26;
            }
        }

        private void paint(Object[] args) {
            try {
                Object inlay = args[0];
                Graphics g = (Graphics) args[1];
                Rectangle targetRegion = (Rectangle) args[2];

                Editor ed = getEditorFromInlay(inlay);
                if (ed == null) {
                    return;
                }

                Graphics2D g2d = (Graphics2D) g.create();
                try {
                    g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                            RenderingHints.VALUE_ANTIALIAS_ON);
                    g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                            RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

                    // 绘制圆角背景
                    Color bgColor = isChinese ? CHINESE_BG : ENGLISH_BG;
                    g2d.setColor(bgColor);
                    RoundRectangle2D.Float bgRect = new RoundRectangle2D.Float(
                            targetRegion.x + 1, targetRegion.y + 2,
                            targetRegion.width - 2, targetRegion.height - 4,
                            4, 4);
                    g2d.fill(bgRect);

                    // 绘制文字
                    g2d.setColor(TEXT_COLOR);
                    Font font = ed.getColorsScheme().getFont(
                            com.intellij.openapi.editor.colors.EditorFontType.PLAIN);
                    Font smallFont = font.deriveFont(Math.max(font.getSize2D() - 2f, 9f));
                    g2d.setFont(smallFont);
                    FontMetrics fm = g2d.getFontMetrics();
                    int textY = targetRegion.y + (targetRegion.height - fm.getAscent()) / 2 + fm.getAscent();
                    int textX = targetRegion.x + 4;
                    g2d.drawString(text, textX, textY);
                } finally {
                    g2d.dispose();
                }
            } catch (Exception e) {
                LOG.debug("绘制指示器失败: " + e.getMessage());
            }
        }

        /**
         * 从 Inlay 对象获取 Editor
         */
        private Editor getEditorFromInlay(Object inlay) {
            try {
                // Inlay 有 getEditor() 方法
                Method getEditor = inlay.getClass().getMethod("getEditor");
                return (Editor) getEditor.invoke(inlay);
            } catch (Exception e) {
                // 回退：直接使用外部的 editor 引用
                return editor;
            }
        }
    }
}
