package com.animation.aaa.source;

import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 选择器求值工具：默认走 jsoup 内置 XPath（JAXP），也支持 CSS（前缀 css:）。
 * XPath 写法：
 *   //div[@class='list']/a        → 元素节点，取 text()
 *   //div[@class='list']/a/@href  → 属性节点，取 href
 *   //div[@class='list']/a/text() → 文本节点，取 text()
 *   @href                         → 相对当前节点取属性
 * CSS 写法（前缀 css:）：
 *   css:a[href*='/detail/']       → 结构不规范的页面（AMP / 畸形嵌套）下，
 *                                   jsoup 的 XPath 会抛 HIERARCHY_REQUEST_ERR，
 *                                   CSS 走的是原生选择器，不受影响
 * 方法：
 *   elements：按选择器取出元素列表（自动剥离 /text() 与 /@attr 尾巴）
 *   text：取第一个非空文本
 *   value：属性尾巴取属性，否则取文本
 *   link：取链接（href → src → 以 http 开头的文本）
 */
public final class XpathUtil {

    private static final Logger log = LoggerFactory.getLogger(XpathUtil.class);
    /** CSS 选择器前缀：jsoup 的 XPath 在畸形 HTML 上会抛 DOMException，用 CSS 绕开 */
    private static final String CSS_PREFIX = "css:";

    /** 尾巴：.../@attr */
    private static final Pattern ATTR_TAIL = Pattern.compile("^(.*)/@([\\w:-]+)$");
    /** 仅属性：@attr 或 ./@attr */
    private static final Pattern ATTR_ONLY = Pattern.compile("^(?:\\.?/)?@([\\w:-]+)$");
    private static final String TEXT_TAIL = "/text()";

    private XpathUtil() {
    }

    /** 选择器拆成「基础路径 + 属性名（可为空）」。 */
    private record Sel(String base, String attr) {
    }

    private static Sel split(String xpath) {
        String xp = xpath == null ? "" : xpath.trim();
        if (xp.endsWith(TEXT_TAIL)) {
            return new Sel(xp.substring(0, xp.length() - TEXT_TAIL.length()), null);
        }
        Matcher only = ATTR_ONLY.matcher(xp);
        if (only.matches()) {
            return new Sel("", only.group(1));
        }
        Matcher tail = ATTR_TAIL.matcher(xp);
        if (tail.matches()) {
            return new Sel(tail.group(1), tail.group(2));
        }
        return new Sel(xp, null);
    }

    /** 按基础路径取元素；空路径 / "." 表示当前节点自身。css: 前缀改走 CSS 选择器。 */
    public static List<Element> elements(Element ctx, String xpath) {
        if (ctx == null) {
            return List.of();
        }
        String raw = xpath == null ? "" : xpath.trim();
        if (raw.startsWith(CSS_PREFIX)) {
            String css = raw.substring(CSS_PREFIX.length()).trim();
            if (css.isEmpty()) {
                return List.of(ctx);
            }
            try {
                return new ArrayList<>(ctx.select(css));
            } catch (Exception e) {
                log.warn("CSS 选择器求值失败: {} ({})", css, e.getMessage());
                return List.of();
            }
        }
        Sel sel = split(raw);
        String base = sel.base();
        if (base.isBlank() || ".".equals(base)) {
            return List.of(ctx);
        }
        try {
            Elements els = ctx.selectXpath(base);
            return new ArrayList<>(els);
        } catch (Exception e) {
            // 选择器写错，或者页面结构畸形导致 jsoup 的 XPath 转换失败：
            // 以前这里静默返回空，表现成「选择器不匹配」，排查很费劲，所以打一条日志。
            log.warn("XPath 求值失败，若该站 HTML 结构不规范请改用 css: 选择器: {} ({})", base, e.getMessage());
            return List.of();
        }
    }

    /** 取第一个非空文本（多值只取首个，足够覆盖搜索结果/分集名称场景）。 */
    public static String text(Element ctx, String xpath) {
        for (Element e : elements(ctx, xpath)) {
            String t = e.text();
            if (t != null && !t.isBlank()) {
                return t.trim();
            }
        }
        return null;
    }

    /** 有 /@attr 尾巴取属性；只有 @attr 时取当前节点属性；否则取文本。 */
    public static String value(Element ctx, String xpath) {
        Sel sel = split(xpath);
        if (sel.attr() == null) {
            return text(ctx, xpath);
        }
        for (Element e : elements(ctx, xpath)) {
            String v = e.attr(sel.attr());
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        if (ctx != null) {
            String v = ctx.attr(sel.attr());
            if (!v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    /** 取链接：href → src → 以 http 开头的可见文本。 */
    public static String link(Element ctx, String xpath) {
        Sel sel = split(xpath);
        if (sel.attr() != null) {
            return value(ctx, xpath);
        }
        for (Element e : elements(ctx, xpath)) {
            String href = e.attr("href");
            if (href.isBlank()) {
                href = e.attr("src");
            }
            if (!href.isBlank()) {
                return href.trim();
            }
            String t = e.text().trim();
            if (t.startsWith("http://") || t.startsWith("https://")) {
                return t;
            }
        }
        return null;
    }
}
