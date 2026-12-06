# -*- coding: utf-8 -*-
"""
动漫之家（Animation Website）— 需求分析 PPTX 生成器
复刻 HTML 版「暗影放映室 × 现代番剧画报」视觉体系，100% 原生可编辑文字与矢量图形。
"""

import os
from pathlib import Path
from pptx import Presentation
from pptx.util import Inches, Pt
from pptx.dml.color import RGBColor
from pptx.enum.text import PP_ALIGN, MSO_ANCHOR
from pptx.enum.shapes import MSO_SHAPE
from pptx.oxml import parse_xml
from pptx.oxml.ns import nsdecls, qn

# Paths
BASE_DIR = Path(__file__).resolve().parent
ASSETS_DIR = BASE_DIR / "assets"
OUT_PPTX = BASE_DIR / "动漫之家-需求分析报告.pptx"

# Palette (Strictly matched to Obsidian Cinema × Editorial Anime)
BG_VOID = RGBColor(0x09, 0x0A, 0x0F)
BG_SURFACE = RGBColor(0x11, 0x14, 0x1F)
BG_ELEVATED = RGBColor(0x17, 0x1B, 0x2B)
BG_DARKER = RGBColor(0x0D, 0x10, 0x1A)
BG_DEAD = RGBColor(0x1D, 0x14, 0x20)

INK_PRIMARY = RGBColor(0xF4, 0xF6, 0xFB)
INK_WHITE = RGBColor(0xFF, 0xFF, 0xFF)
INK_SECONDARY = RGBColor(0xB8, 0xC0, 0xD6)
INK_MUTED = RGBColor(0x7C, 0x85, 0xA2)

CRIMSON = RGBColor(0xFF, 0x33, 0x55)
CRIMSON_LIGHT = RGBColor(0xFF, 0x85, 0x99)
CRIMSON_DARK = RGBColor(0x2B, 0x12, 0x1C)

CYAN = RGBColor(0x2E, 0xE6, 0xD6)
CYAN_LIGHT = RGBColor(0x7D, 0xF5, 0xEB)
CYAN_DARK = RGBColor(0x10, 0x26, 0x2B)

PURPLE = RGBColor(0x8B, 0x7B, 0xFF)
BORDER_SUBTLE = RGBColor(0x24, 0x29, 0x3D)
BORDER_STRONG = RGBColor(0x36, 0x3D, 0x57)

FONT_CN = "Microsoft YaHei"
FONT_NUM = "Segoe UI"


def set_slide_bg(slide, color=BG_VOID):
    bg = slide.background
    fill = bg.fill
    fill.solid()
    fill.fore_color.rgb = color


def add_fade_transition(slide, speed="med"):
    """Inject native OOXML fade transition for smooth cinema-like slide switching."""
    trans = parse_xml(f'<p:transition {nsdecls("p")} spd="{speed}"><p:fade/></p:transition>')
    slide._element.append(trans)


def add_rect(slide, left, top, width, height, fill_color=BG_SURFACE,
             line_color=None, line_pt=1.0, rounded=False, radius=0.06):
    shape_type = MSO_SHAPE.ROUNDED_RECTANGLE if rounded else MSO_SHAPE.RECTANGLE
    shape = slide.shapes.add_shape(shape_type, Inches(left), Inches(top), Inches(width), Inches(height))
    if rounded and hasattr(shape, "adjustments") and len(shape.adjustments) > 0:
        shape.adjustments[0] = radius
    if fill_color is None:
        shape.fill.background()
    else:
        shape.fill.solid()
        shape.fill.fore_color.rgb = fill_color
    if line_color is None:
        shape.line.fill.background()
    else:
        shape.line.color.rgb = line_color
        shape.line.width = Pt(line_pt)
    shape.shadow.inherit = False
    return shape


def add_scrim_gradient(slide, left, top, width, height):
    """Left-to-right cinematic dark scrim over cover hero image using OOXML gradFill."""
    shape = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(left), Inches(top), Inches(width), Inches(height))
    shape.line.fill.background()
    shape.shadow.inherit = False
    spPr = shape._element.spPr
    for child in list(spPr):
        if child.tag.endswith("solidFill") or child.tag.endswith("noFill") or child.tag.endswith("gradFill"):
            spPr.remove(child)
    grad_xml = parse_xml(f'''
        <a:gradFill {nsdecls("a")} flip="none" rotWithShape="1">
          <a:gsLst>
            <a:gs pos="0"><a:srgbClr val="07080D"><a:alpha val="98000"/></a:srgbClr></a:gs>
            <a:gs pos="38000"><a:srgbClr val="07080D"><a:alpha val="92000"/></a:srgbClr></a:gs>
            <a:gs pos="65000"><a:srgbClr val="07080D"><a:alpha val="55000"/></a:srgbClr></a:gs>
            <a:gs pos="100000"><a:srgbClr val="07080D"><a:alpha val="18000"/></a:srgbClr></a:gs>
          </a:gsLst>
          <a:lin ang="0" scaled="1"/>
        </a:gradFill>
    ''')
    spPr.append(grad_xml)
    return shape


def add_text(slide, left, top, width, height, text, size=14, color=INK_PRIMARY,
             bold=False, font=FONT_CN, align=PP_ALIGN.LEFT, valign=MSO_ANCHOR.TOP,
             line_spacing=1.25):
    tb = slide.shapes.add_textbox(Inches(left), Inches(top), Inches(width), Inches(height))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.vertical_anchor = valign
    tf.margin_left = Inches(0.02)
    tf.margin_right = Inches(0.02)
    tf.margin_top = Inches(0.02)
    tf.margin_bottom = Inches(0.02)
    p = tf.paragraphs[0]
    p.alignment = align
    p.line_spacing = line_spacing
    run = p.add_run()
    run.text = text
    run.font.name = font
    run.font.size = Pt(size)
    run.font.bold = bold
    run.font.color.rgb = color
    return tb


def add_pill(slide, left, top, width, height, text, bg=BG_ELEVATED,
             fg=INK_SECONDARY, border=BORDER_SUBTLE, size=10, bold=True):
    rect = add_rect(slide, left, top, width, height, fill_color=bg, line_color=border, line_pt=0.8, rounded=True, radius=0.18)
    tf = rect.text_frame
    tf.word_wrap = False
    tf.vertical_anchor = MSO_ANCHOR.MIDDLE
    tf.margin_left = Inches(0.06)
    tf.margin_right = Inches(0.06)
    tf.margin_top = Inches(0.01)
    tf.margin_bottom = Inches(0.01)
    p = tf.paragraphs[0]
    p.alignment = PP_ALIGN.CENTER
    r = p.add_run()
    r.text = text
    r.font.name = FONT_CN
    r.font.size = Pt(size)
    r.font.bold = bold
    r.font.color.rgb = fg
    return rect


def add_header(slide, chapter_code, chapter_title, page_num, total_pages=10):
    """Consistent editorial slide header + top glowing progress bar."""
    # Top 3px full-width progress bar
    pct = page_num / total_pages
    add_rect(slide, 0, 0, 13.333, 0.04, fill_color=RGBColor(0x16, 0x1A, 0x29))
    add_rect(slide, 0, 0, 13.333 * pct, 0.04, fill_color=CRIMSON if page_num <= 5 else CYAN)

    # Chapter badge + name
    add_pill(slide, 0.65, 0.42, 1.85, 0.30, chapter_code, bg=CRIMSON_DARK, fg=CRIMSON, border=CRIMSON, size=9.5)
    add_text(slide, 2.62, 0.43, 6.5, 0.30, chapter_title, size=12, color=INK_SECONDARY, bold=False)

    # Right counter + mini progress track
    add_text(slide, 10.65, 0.43, 0.9, 0.28, f"{page_num:02d} / {total_pages:02d}", size=10.5,
             color=INK_MUTED, font=FONT_NUM, bold=True, align=PP_ALIGN.RIGHT)
    add_rect(slide, 11.65, 0.54, 1.03, 0.05, fill_color=RGBColor(0x23, 0x28, 0x3B))
    add_rect(slide, 11.65, 0.54, 1.03 * pct, 0.05, fill_color=CYAN if page_num > 5 else CRIMSON)

    # Subtle divider line
    add_rect(slide, 0.65, 0.86, 12.03, 0.012, fill_color=BORDER_SUBTLE)


def add_bullets(slide, left, top, width, height, items, size=11.5, color=INK_SECONDARY,
                bullet_color=CRIMSON, space_after=6):
    tb = slide.shapes.add_textbox(Inches(left), Inches(top), Inches(width), Inches(height))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.margin_left = Inches(0.02)
    tf.margin_top = Inches(0.02)
    for i, item in enumerate(items):
        p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
        p.space_after = Pt(space_after)
        p.line_spacing = 1.25
        r_dot = p.add_run()
        r_dot.text = "▪  "
        r_dot.font.name = FONT_CN
        r_dot.font.size = Pt(size)
        r_dot.font.color.rgb = bullet_color
        r_txt = p.add_run()
        r_txt.text = item
        r_txt.font.name = FONT_CN
        r_txt.font.size = Pt(size)
        r_txt.font.color.rgb = color
    return tb


def build():
    prs = Presentation()
    prs.slide_width = Inches(13.333)
    prs.slide_height = Inches(7.5)
    blank = prs.slide_layouts[6]

    # ==========================================================
    # SLIDE 01: COVER
    # ==========================================================
    s1 = prs.slides.add_slide(blank)
    set_slide_bg(s1, BG_VOID)
    add_fade_transition(s1)

    hero_img = ASSETS_DIR / "hero-cinema.jpg"
    if hero_img.exists():
        s1.shapes.add_picture(str(hero_img), Inches(0), Inches(0), width=Inches(13.333), height=Inches(7.5))
    add_scrim_gradient(s1, 0, 0, 13.333, 7.5)

    # Top brand bar
    add_rect(s1, 0.72, 0.58, 0.055, 0.42, fill_color=CRIMSON)
    add_text(s1, 0.88, 0.55, 5.2, 0.28, "动漫之家 · ANIMATION WEBSITE", size=14, color=INK_WHITE, bold=True)
    add_text(s1, 0.88, 0.81, 5.2, 0.22, "PRODUCT REQUIREMENTS SPECIFICATION", size=9.5, color=INK_MUTED, font=FONT_NUM, bold=True)
    add_pill(s1, 9.35, 0.60, 3.25, 0.34, "SYSTEM ARCHITECTURE & REQUIREMENTS · 2026",
             bg=BG_DARKER, fg=INK_SECONDARY, border=BORDER_STRONG, size=9)

    # Main cover title
    add_rect(s1, 0.72, 1.98, 0.36, 0.025, fill_color=CYAN)
    add_text(s1, 1.18, 1.84, 5.0, 0.32, "全栈番剧生态平台深度复盘", size=13, color=CYAN, bold=True)
    add_text(s1, 0.72, 2.25, 7.2, 1.65, "动漫之家网站\n系统需求分析报告", size=48, color=INK_WHITE, bold=True, line_spacing=1.12)
    add_text(s1, 0.72, 4.10, 6.4, 0.95,
             "融合 Bangumi 2.9 万部全量番剧目录、多源规则聚合流式播放、实时 WebSocket 社区互动与浏览器端 VFS AI 热改能力的一站式现代二次元内容平台。",
             size=15, color=INK_SECONDARY, line_spacing=1.45)

    # Bottom 4 metrics
    add_rect(s1, 0.72, 5.48, 8.2, 0.015, fill_color=BORDER_STRONG)
    metrics = [
        ("29,000+", "全量 Bangumi 番剧条目与当季周更表"),
        ("15 张", "高内聚 MySQL 8.4 核心领域数据表"),
        ("0.2 ms", "物化标签计数与反向索引极速检索"),
        ("100%", "Redis / RabbitMQ 无依赖弹性降级可用"),
    ]
    for idx, (val, label) in enumerate(metrics):
        mx = 0.72 + idx * 2.12
        add_text(s1, mx, 5.68, 2.0, 0.55, val, size=27, color=INK_WHITE, font=FONT_NUM, bold=True)
        add_text(s1, mx, 6.26, 1.95, 0.55, label, size=10.5, color=INK_SECONDARY, line_spacing=1.3)

    # ==========================================================
    # SLIDE 02: CONTEXT & PAIN POINTS
    # ==========================================================
    s2 = prs.slides.add_slide(blank)
    set_slide_bg(s2)
    add_fade_transition(s2)
    add_header(s2, "01 / CONTEXT", "项目背景与核心痛点剖析", 2)

    # Left column
    add_text(s2, 0.65, 1.15, 5.0, 1.15, "打破追番生态的\n四重体验割裂", size=34, color=INK_WHITE, bold=True, line_spacing=1.15)
    add_text(s2, 0.65, 2.45, 4.8, 0.95,
             "二次元用户在「查资料、找播放源、写评价、聊同好」之间长期被迫跨 3–5 个平台来回切换，数据资产无法沉淀。",
             size=13.5, color=INK_SECONDARY, line_spacing=1.45)

    # Vision quote card
    add_rect(s2, 0.65, 3.68, 4.85, 2.05, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.05)
    add_rect(s2, 0.65, 3.68, 0.07, 2.05, fill_color=CRIMSON)
    add_text(s2, 0.95, 3.92, 4.2, 0.30, "核心产品愿景", size=11.5, color=CRIMSON, bold=True)
    add_text(s2, 0.95, 4.30, 4.3, 1.25,
             "以权威番剧元数据为底座，打造「发现 → 聚合播放 → 实时社交 → AI 自主定制」的端到端追番闭环。",
             size=16, color=INK_PRIMARY, bold=True, line_spacing=1.45)

    pills = [("权威元数据自愈", CRIMSON_DARK, CRIMSON_LIGHT), ("多源零代码扩展", BG_ELEVATED, INK_SECONDARY),
             ("实时双向社区", CYAN_DARK, CYAN_LIGHT), ("2C2G 容器交付", BG_ELEVATED, INK_SECONDARY)]
    for i, (ptxt, pbg, pfg) in enumerate(pills):
        px = 0.65 + (i % 2) * 2.48
        py = 6.02 + (i // 2) * 0.44
        add_pill(s2, px, py, 2.34, 0.34, ptxt, bg=pbg, fg=pfg, border=BORDER_SUBTLE, size=10)

    # Right 4 pain rows
    pains = [
        ("01", "目录与更新信息碎片化", "新番排期分散在不同版权站，缺少统一中文简介、评分、标签与周更日历视图。", "Bangumi 全量+增量同步"),
        ("02", "播放源易失效、续播断层", "单一资源站经常线路卡顿或下架，换源后找不到上次观看到的集数与进度秒数。", "规则引擎 + 5s 快照续播"),
        ("03", "看完即走，社区反馈延迟", "缺乏轻量级半星短评、楼中楼讨论与即时私信，互动通知往往滞后或丢失。", "WS 实时推送 + 离线落库"),
        ("04", "前端界面固化，个性化门槛高", "传统影视站布局一成不变，用户想微调卡片密度或配色样式必须改代码重部署。", "浏览器端 VFS AI 热改"),
    ]
    for i, (num, title, desc, sol) in enumerate(pains):
        ry = 1.18 + i * 1.46
        add_rect(s2, 5.88, ry, 6.80, 1.28, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.06)
        add_text(s2, 6.08, ry + 0.32, 0.72, 0.60, num, size=26, color=CRIMSON, font=FONT_NUM, bold=True)
        add_text(s2, 6.84, ry + 0.18, 3.65, 0.34, title, size=15, color=INK_PRIMARY, bold=True)
        add_text(s2, 6.84, ry + 0.56, 3.65, 0.62, desc, size=11, color=INK_SECONDARY, line_spacing=1.35)
        add_rect(s2, 10.60, ry + 0.24, 0.012, 0.80, fill_color=BORDER_SUBTLE)
        add_text(s2, 10.72, ry + 0.28, 1.82, 0.26, "系统对策", size=9.5, color=CYAN, bold=True, align=PP_ALIGN.RIGHT)
        add_text(s2, 10.72, ry + 0.58, 1.82, 0.45, sol, size=11.5, color=INK_WHITE, bold=True, align=PP_ALIGN.RIGHT)

    # ==========================================================
    # SLIDE 03: TARGET PERSONAS & JOURNEY
    # ==========================================================
    s3 = prs.slides.add_slide(blank)
    set_slide_bg(s3)
    add_fade_transition(s3)
    add_header(s3, "02 / PERSONAS", "目标用户画像与典型业务旅程", 3)

    add_text(s3, 0.65, 1.05, 11.5, 0.52, "三类核心角色，精准覆盖消费、互动与运维全周期", size=30, color=INK_WHITE, bold=True)
    add_text(s3, 0.65, 1.60, 11.5, 0.36, "明确不同受众的高频触发路径，指导前后端接口优先级与界面信息密度设计。", size=13.5, color=INK_SECONDARY)

    lanes = [
        ("重度追番观众", "核心消费群体 · 日活主力\n关注新番更新与流畅续播", CRIMSON,
         "一眼看清今天更新哪部新番，点开即可稳定播放并记住看到第几秒。",
         "首页周更表 → 详情页「立即观看」→ 自动探活换源 → 5秒心跳续播",
         "视图：HomeView / DetailView / WatchView / PlayHistoryView",
         "毫秒级目录筛选 + 跨设备续播快照不丢失"),
        ("社区同好与评测者", "内容共创群体 · 留存引擎\n热衷打分、写评与同好交流", CYAN,
         "系统管理「想看/在看/看过」资产，发表精细半星评价并实时收到回复提醒。",
         "标记追番状态 → 0.5星步进点评 → 楼中楼互动点赞 → 铃铛私信深聊",
         "视图：MyCollectionView / DetailView / NotificationBell / ChatView",
         "WebSocket 毫秒级红点推达 + 离线通知零遗漏"),
        ("极客玩家与自部署站长", "生态维护群体 · 扩展核心\n追求低成本部署与灵活定制", PURPLE,
         "2C2G 小主机一键拉起；新增视频源不改 Java 代码；可随时微调前端界面。",
         "Docker Compose 一键编排 → 插入 source_rule 规则 → VFS AI 热改页面",
         "能力：docker-compose profiles / source_rule / frontend AI VFS",
         "零代码扩源 + 中间件宕机自动无感降级"),
    ]
    for i, (role, meta, bar_col, need, journey, views, kpi) in enumerate(lanes):
        ly = 2.16 + i * 1.65
        add_rect(s3, 0.65, ly, 12.03, 1.46, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.05)
        add_rect(s3, 0.65, ly, 2.55, 1.46, fill_color=BG_ELEVATED, line_color=BORDER_SUBTLE)
        add_rect(s3, 0.65, ly, 0.07, 1.46, fill_color=bar_col)
        add_text(s3, 0.90, ly + 0.25, 2.2, 0.40, role, size=17, color=INK_WHITE, bold=True)
        add_text(s3, 0.90, ly + 0.70, 2.2, 0.62, meta, size=10.5, color=INK_MUTED, line_spacing=1.35)

        # Col 2: Need
        add_text(s3, 3.42, ly + 0.20, 2.8, 0.24, "核心诉求", size=9.5, color=INK_MUTED, bold=True)
        add_text(s3, 3.42, ly + 0.48, 2.85, 0.85, need, size=12, color=INK_PRIMARY, line_spacing=1.38)
        add_rect(s3, 6.40, ly + 0.20, 0.012, 1.06, fill_color=BORDER_SUBTLE)

        # Col 3: Journey
        add_text(s3, 6.60, ly + 0.20, 3.2, 0.24, "典型高频旅程", size=9.5, color=INK_MUTED, bold=True)
        add_text(s3, 6.60, ly + 0.46, 3.25, 0.52, journey, size=11.5, color=INK_PRIMARY, bold=True, line_spacing=1.3)
        add_text(s3, 6.60, ly + 1.02, 3.25, 0.32, views, size=9.5, color=INK_MUTED)
        add_rect(s3, 9.95, ly + 0.20, 0.012, 1.06, fill_color=BORDER_SUBTLE)

        # Col 4: KPI
        add_text(s3, 10.15, ly + 0.20, 2.35, 0.24, "关键体验指标", size=9.5, color=INK_MUTED, bold=True)
        add_text(s3, 10.15, ly + 0.50, 2.35, 0.80, kpi, size=12.5, color=CYAN, bold=True, line_spacing=1.35)

    # ==========================================================
    # SLIDE 04: FUNCTIONAL BLUEPRINT (2x3 MATRIX)
    # ==========================================================
    s4 = prs.slides.add_slide(blank)
    set_slide_bg(s4)
    add_fade_transition(s4)
    add_header(s4, "03 / BLUEPRINT", "系统功能需求全景架构", 4)

    add_text(s4, 0.65, 1.05, 11.8, 0.50, "六大业务域协同，覆盖 10 大前端视图与 9 组 REST 服务", size=30, color=INK_WHITE, bold=True)
    add_text(s4, 0.65, 1.58, 11.8, 0.34, "前后端完全解耦（Vue 3 + Vite 6 + Spring Boot 4 + Java 21），全部核心模块均已实现并上线验证。", size=13.5, color=INK_SECONDARY)

    modules = [
        ("01 番剧目录与同步引擎", "AnimeController", CRIMSON, [
            "当季新番按周一至周日分组展示与热度排序",
            "2.9 万部全量目录关键词检索与热门标签筛选",
            "空库自动全量建库 + 尾部秒级增量定时同步",
            "详情页按需懒补总集数、中文简介与完整标签",
        ], "/api/anime/*", "4 核心数据表"),
        ("02 多源聚合与流式播放", "SourceController", CRIMSON, [
            "规则表驱动支持 XPath / JSON API / MacCMS",
            "单源/批量健康探活、搜索匹配与多线路分集",
            "Nginx 关缓冲 + 后端流式代理防跨域防盗链",
            "每 5 秒上报心跳快照，支持换源精准续播",
        ], "/api/source/* · /play-history/*", "hls.js + 规则驱动"),
        ("03 评分评论与追番资产", "Comment & Collection", CRIMSON, [
            "0.5–5.0 星半星精度评分，主评一人一条可更新",
            "不限层级的楼中楼回复机制与幂等点赞/取消",
            "五态追番：想看 / 在看 / 看过 / 搁置 / 丢弃",
            "个人收藏分页聚合视图与详情页状态实时回填",
        ], "/api/comment/* · /collection/*", "强一致业务约束"),
        ("04 实时通知与一对一私信", "Notify & Message", CYAN, [
            "WebSocket (/ws/notify) 握手鉴权与在线推红点",
            "评论被回复、被点赞消息落库，离线不丢失",
            "两人唯一会话（字典序去重）与最新摘要冗余",
            "RabbitMQ 异步削峰 + 死信毒丸隔离防阻塞",
        ], "/ws/notify · /api/dm/*", "在线推 + 离线存"),
        ("05 用户中心与双 Token 安全", "UserController", CYAN, [
            "Access (15m) + Refresh (7d) 双 Token 轮换",
            "登出立即写入 Redis jti 黑名单并注销白名单",
            "BCrypt 高强度密码哈希与路由全局守卫拦截",
            "阿里云 OSS 头像直传存储与个人资料管理",
        ], "/user/* · TokenInterceptor", "JJWT 0.12 + OSS"),
        ("06 浏览器端 VFS AI 热改", "frontend/src/ai", CYAN, [
            "全站路由统一封装 withVfsComponent 零开销",
            "内置多模型对话面板，自然语言定制前端界面",
            "虚拟文件系统（VFS）暂存补丁并实时编译",
            "VerifyGate 需求自检门禁 + 一键撤销回滚",
        ], "llmClient · vfs · runtimeLoader", "创新差异化亮点"),
    ]
    for i, (mtitle, mcode, accent, bullets, foot_l, foot_r) in enumerate(modules):
        col = i % 3
        row = i // 3
        mx = 0.65 + col * 4.10
        my = 2.12 + row * 2.52
        add_rect(s4, mx, my, 3.84, 2.34, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.05)
        add_rect(s4, mx, my, 3.84, 0.04, fill_color=accent)
        add_text(s4, mx + 0.18, my + 0.15, 2.35, 0.34, mtitle, size=14.5, color=INK_WHITE, bold=True)
        add_pill(s4, mx + 2.52, my + 0.16, 1.16, 0.25, mcode, bg=BG_ELEVATED, fg=INK_MUTED, border=BORDER_SUBTLE, size=8, bold=False)
        add_bullets(s4, mx + 0.18, my + 0.56, 3.50, 1.32, bullets, size=10.5, color=INK_SECONDARY, bullet_color=accent, space_after=4)
        add_rect(s4, mx + 0.18, my + 1.94, 3.48, 0.01, fill_color=BORDER_SUBTLE)
        add_text(s4, mx + 0.18, my + 2.00, 2.25, 0.24, foot_l, size=9, color=INK_MUTED, font=FONT_NUM)
        add_text(s4, mx + 2.40, my + 2.00, 1.26, 0.24, foot_r, size=9.5, color=accent, bold=True, align=PP_ALIGN.RIGHT)

    # ==========================================================
    # SLIDE 05: CORE REQ I — CATALOG ENGINE & HI-FI UI MOCKUP
    # ==========================================================
    s5 = prs.slides.add_slide(blank)
    set_slide_bg(s5)
    add_fade_transition(s5)
    add_header(s5, "04 / CATALOG ENGINE", "核心需求一：2.9 万部番剧发现与目录体系", 5)

    add_text(s5, 0.65, 1.05, 11.8, 0.50, "权威元数据驱动，毫秒级多维筛选与自动化同步", size=30, color=INK_WHITE, bold=True)

    # Left: Browser Mockup Frame (native vector UI)
    bx, by, bw, bh = 0.65, 1.78, 7.25, 5.10
    add_rect(s5, bx, by, bw, bh, fill_color=BG_DARKER, line_color=BORDER_STRONG, rounded=True, radius=0.03)
    add_rect(s5, bx, by, bw, 0.36, fill_color=RGBColor(0x14, 0x18, 0x27), line_color=BORDER_SUBTLE)
    for di, dc in enumerate([RGBColor(0xFF, 0x5F, 0x56), RGBColor(0xFF, 0xBD, 0x2E), RGBColor(0x27, 0xC9, 0x3F)]):
        dot = s5.shapes.add_shape(MSO_SHAPE.OVAL, Inches(bx + 0.16 + di * 0.18), Inches(by + 0.12), Inches(0.11), Inches(0.11))
        dot.fill.solid(); dot.fill.fore_color.rgb = dc; dot.line.fill.background()
    add_text(s5, bx + 1.15, by + 0.06, 4.7, 0.24, "参考界面 · 同类旗舰番剧发现与目录交互模型", size=9.5, color=INK_MUTED, align=PP_ALIGN.CENTER)
    add_text(s5, bx + 5.9, by + 0.06, 1.2, 0.24, "29,418 部已收录", size=9, color=CYAN, bold=True, align=PP_ALIGN.RIGHT)

    # Mock sidebar
    add_rect(s5, bx + 0.02, by + 0.38, 1.25, bh - 0.40, fill_color=RGBColor(0x0A, 0x0C, 0x14))
    navs = [("当季周更", "42", False), ("全量番剧库", "2.9W", True), ("我的收藏", "128", False), ("播放记录", "19", False), ("私信通知", "● 3", False)]
    for ni, (nt, nv, active) in enumerate(navs):
        ny = by + 0.56 + ni * 0.46
        if active:
            add_rect(s5, bx + 0.10, ny, 1.08, 0.36, fill_color=CRIMSON_DARK, line_color=CRIMSON, rounded=True, radius=0.14)
        add_text(s5, bx + 0.14, ny + 0.06, 0.72, 0.24, nt, size=9, color=INK_WHITE if active else INK_MUTED, bold=active)
        add_text(s5, bx + 0.80, ny + 0.06, 0.34, 0.24, nv, size=8.5, color=CRIMSON if "●" in nv else INK_MUTED, align=PP_ALIGN.RIGHT)

    # Mock banner
    add_rect(s5, bx + 1.44, by + 0.56, 5.60, 1.28, fill_color=RGBColor(0x28, 0x13, 0x29), line_color=BORDER_STRONG, rounded=True, radius=0.06)
    add_pill(s5, bx + 1.62, by + 0.72, 1.75, 0.24, "周三更新 · 当季热度 TOP 1", bg=CRIMSON_DARK, fg=CRIMSON_LIGHT, border=CRIMSON, size=8.5)
    add_text(s5, bx + 1.62, by + 1.02, 4.5, 0.36, "星穹边境：黎明回响", size=17, color=INK_WHITE, bold=True)
    add_text(s5, bx + 1.62, by + 1.42, 4.8, 0.26, "科幻 / 机战 / 悬疑 · Bangumi 9.1 分 · 12,480 人在看", size=9.5, color=INK_SECONDARY)

    # Mock filter tags
    tags = [("全部热门", True), ("科幻机战", False), ("奇幻冒险", False), ("悬疑推理", False), ("治愈日常", False)]
    for ti, (tt, tactive) in enumerate(tags):
        add_pill(s5, bx + 1.44 + ti * 1.02, by + 2.00, 0.94, 0.28, tt,
                 bg=CRIMSON if tactive else BG_ELEVATED, fg=INK_WHITE if tactive else INK_SECONDARY,
                 border=CRIMSON if tactive else BORDER_SUBTLE, size=9)

    # Mock 4 poster cards
    posters = [
        ("星穹边境：黎明", "2026 · 科幻 · 周三", "9.1", "更新至12集", RGBColor(0x2E, 0x1D, 0x3D)),
        ("苍穹织梦录", "2025 · 奇幻 · 周五", "8.9", "全24集", RGBColor(0x13, 0x33, 0x3E)),
        ("白夜侦探事务所", "2026 · 悬疑 · 周日", "8.7", "更新至08集", RGBColor(0x2B, 0x1C, 0x42)),
        ("海风轻音社", "2026 · 日常 · 周六", "8.5", "更新至10集", RGBColor(0x3B, 0x22, 0x27)),
    ]
    for pi, (pn, pm, ps, pep, pcol) in enumerate(posters):
        px = bx + 1.44 + pi * 1.42
        py = by + 2.44
        add_rect(s5, px, py, 1.32, 2.26, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.06)
        add_rect(s5, px + 0.02, py + 0.02, 1.28, 1.56, fill_color=pcol, rounded=True, radius=0.05)
        add_pill(s5, px + 0.08, py + 0.10, 0.42, 0.22, ps, bg=BG_VOID, fg=CYAN, border=CYAN, size=8.5)
        add_pill(s5, px + 0.56, py + 0.10, 0.68, 0.22, pep, bg=CRIMSON, fg=INK_WHITE, border=CRIMSON, size=7.5)
        add_text(s5, px + 0.08, py + 1.66, 1.18, 0.26, pn, size=9.5, color=INK_PRIMARY, bold=True)
        add_text(s5, px + 0.08, py + 1.94, 1.18, 0.22, pm, size=8, color=INK_MUTED)

    # Right 4 spec cards
    specs5 = [
        ("双表冷热分离设计", "bgm_subject / bgm_anime", CRIMSON,
         "当季新番表专注周一至周日排期与热度排序；全量目录表承载约 2.9 万部历史番剧，兼顾首页极速加载与全库深度检索。"),
        ("启动自愈 + 尾部增量", "CatalogBootstrapRunner", CYAN,
         "空库启动时自动触发全量拉取；日常定时任务利用 Bangumi ID 升序规律，仅对比总数并拉取尾部新番，实现秒级增量同步。"),
        ("反向索引与物化统计", "18 万行 → 0.2ms", CYAN,
         "将逗号标签拆分为 bgm_anime_tag 反向索引，配合 bgm_tag_stat 事务级覆盖快照，彻底消灭全表扫描。"),
        ("详情懒补与防盗链直连", "no-referrer", INK_SECONDARY,
         "总集数与完整简介按访问触发懒补落库；前端全局配置无 Referer 策略，封面直连图床不占服务器磁盘与带宽。"),
    ]
    for i, (st, sb, scol, sd) in enumerate(specs5):
        sy = 1.78 + i * 1.31
        add_rect(s5, 8.22, sy, 4.46, 1.18, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.06)
        add_text(s5, 8.40, sy + 0.12, 2.35, 0.30, st, size=13.5, color=INK_WHITE, bold=True)
        add_pill(s5, 10.72, sy + 0.12, 1.80, 0.24, sb, bg=BG_ELEVATED, fg=scol, border=BORDER_SUBTLE, size=8.2)
        add_text(s5, 8.40, sy + 0.46, 4.10, 0.66, sd, size=10.5, color=INK_SECONDARY, line_spacing=1.32)

    # ==========================================================
    # SLIDE 06: CORE REQ II — MULTI-SOURCE PLAYER (IMAGE SHOWCASE)
    # ==========================================================
    s6 = prs.slides.add_slide(blank)
    set_slide_bg(s6)
    add_fade_transition(s6)
    add_header(s6, "05 / STREAMING ENGINE", "核心需求二：多源规则聚合播放与断点续播", 6)

    add_text(s6, 0.65, 1.05, 11.8, 0.50, "规则驱动零代码扩源，打造影院级高可用播放体验", size=30, color=INK_WHITE, bold=True)

    # Left 4 pipeline steps
    pipes = [
        ("STEP 01 · RULE-DRIVEN PARSING", "三模视频源规则引擎（source_rule）", CRIMSON,
         "支持 XPath 网页抓取 / JSON API / 苹果 CMS 采集三种模式，内置自定义请求头与多段 play_cfg 链式解析，新增站点只需入库一条规则。"),
        ("STEP 02 · HEALTH PROBE & MULTI-ROUTE", "并发探活与多线路无缝切换", CRIMSON,
         "提供 /api/source/probe/batch 批量探活与关键词匹配；播放页自动聚合多条线路与分集列表，单源异常秒切备用路线。"),
        ("STEP 03 · STREAMING PROXY & HLS", "流式反代与防跨域播放", CYAN,
         "前端集成 hls.js 播放 m3u8/mp4；后端提供 /api/source/proxy 并于 Nginx 层关闭 buffering，实现低延迟流式透传与分片下载。"),
        ("STEP 04 · 5-SEC SNAPSHOT RESUME", "每 5 秒心跳上报与快照续播", CYAN,
         "观看中每 5 秒及暂停/关闭页时上报进度至 user_play_history，冗余番名/封面/源名快照，源站改名后仍可精准定位续播。"),
    ]
    for i, (pk, pt, pcol, pd) in enumerate(pipes):
        py = 1.78 + i * 1.31
        add_rect(s6, 0.65, py, 4.68, 1.18, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.05)
        add_rect(s6, 0.65, py, 0.06, 1.18, fill_color=pcol)
        add_text(s6, 0.84, py + 0.09, 4.3, 0.22, pk, size=8.5, color=pcol, font=FONT_NUM, bold=True)
        add_text(s6, 0.84, py + 0.30, 4.3, 0.28, pt, size=13, color=INK_WHITE, bold=True)
        add_text(s6, 0.84, py + 0.60, 4.32, 0.54, pd, size=10, color=INK_SECONDARY, line_spacing=1.28)

    # Right: Browser showcase with actual generated player UI image
    fx, fy, fw, fh = 5.65, 1.78, 7.03, 5.10
    add_rect(s6, fx, fy, fw, fh, fill_color=BG_DARKER, line_color=BORDER_STRONG, rounded=True, radius=0.03)
    add_rect(s6, fx, fy, fw, 0.36, fill_color=RGBColor(0x14, 0x18, 0x27), line_color=BORDER_SUBTLE)
    for di, dc in enumerate([RGBColor(0xFF, 0x5F, 0x56), RGBColor(0xFF, 0xBD, 0x2E), RGBColor(0x27, 0xC9, 0x3F)]):
        dot = s6.shapes.add_shape(MSO_SHAPE.OVAL, Inches(fx + 0.16 + di * 0.18), Inches(fy + 0.12), Inches(0.11), Inches(0.11))
        dot.fill.solid(); dot.fill.fore_color.rgb = dc; dot.line.fill.background()
    add_text(s6, fx + 1.0, fy + 0.06, 4.7, 0.24, "参考界面 · 暗影影院级多源播放器与侧边社区互动视图", size=9.5, color=INK_MUTED, align=PP_ALIGN.CENTER)
    add_text(s6, fx + 5.75, fy + 0.06, 1.15, 0.24, "● HLS 1080P", size=9, color=CRIMSON, bold=True, align=PP_ALIGN.RIGHT)

    player_img = ASSETS_DIR / "ref-player-community-ui.jpg"
    if player_img.exists():
        s6.shapes.add_picture(str(player_img), Inches(fx + 0.04), Inches(fy + 0.38), width=Inches(fw - 0.08), height=Inches(4.24))

    add_rect(s6, fx, fy + 4.64, fw, 0.44, fill_color=RGBColor(0x12, 0x15, 0x22), line_color=BORDER_SUBTLE)
    add_text(s6, fx + 0.18, fy + 4.74, 5.2, 0.26, "全屏独立观看页（/watch/:id）· 多线路切换 · 分集网格 · 边看边评", size=10, color=INK_SECONDARY)
    add_text(s6, fx + 5.5, fy + 4.74, 1.35, 0.26, "5s AUTO-SYNC", size=10, color=CYAN, font=FONT_NUM, bold=True, align=PP_ALIGN.RIGHT)

    # ==========================================================
    # SLIDE 07: CORE REQ III — REALTIME SOCIAL & FLOW DIAGRAM
    # ==========================================================
    s7 = prs.slides.add_slide(blank)
    set_slide_bg(s7)
    add_fade_transition(s7)
    add_header(s7, "06 / REALTIME SOCIAL", "核心需求三：深度社区互动与实时消息闭环", 7)

    add_text(s7, 0.65, 1.05, 11.8, 0.50, "在线推红点、离线不丢件，构建高粘性追番社交场", size=30, color=INK_WHITE, bold=True)

    # Upper Flow Panel
    add_rect(s7, 0.65, 1.74, 12.03, 2.38, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.05)
    add_text(s7, 0.88, 1.88, 8.5, 0.30, "实时通知与私信异步消息链路（WebSocket + RabbitMQ + 死信兜底）", size=13.5, color=INK_WHITE, bold=True)
    add_pill(s7, 9.85, 1.88, 2.60, 0.28, "在线直推 · 离线落库 · 毒丸隔离", bg=CYAN_DARK, fg=CYAN_LIGHT, border=CYAN, size=9)

    # Vector Flow Nodes
    # Node 1
    add_rect(s7, 0.88, 2.42, 2.20, 1.38, fill_color=BG_ELEVATED, line_color=CRIMSON, line_pt=1.2, rounded=True, radius=0.08)
    add_text(s7, 1.02, 2.54, 1.95, 0.22, "01 USER ACTIONS", size=8.5, color=CRIMSON, font=FONT_NUM, bold=True)
    add_text(s7, 1.02, 2.82, 1.95, 0.32, "互动事件触发", size=14, color=INK_WHITE, bold=True)
    add_text(s7, 1.02, 3.22, 1.95, 0.44, "楼中楼回复 / 评论点赞\n一对一发送私信", size=9.5, color=INK_SECONDARY, line_spacing=1.25)

    # Arrow 1->2
    arr1 = s7.shapes.add_shape(MSO_SHAPE.RIGHT_ARROW, Inches(3.16), Inches(3.00), Inches(0.42), Inches(0.22))
    arr1.fill.solid(); arr1.fill.fore_color.rgb = CYAN; arr1.line.fill.background()

    # Node 2
    add_rect(s7, 3.66, 2.42, 2.35, 1.38, fill_color=BG_ELEVATED, line_color=BORDER_STRONG, line_pt=1.2, rounded=True, radius=0.08)
    add_text(s7, 3.80, 2.54, 2.1, 0.22, "02 ASYNC BUS / FALLBACK", size=8.5, color=CYAN, font=FONT_NUM, bold=True)
    add_text(s7, 3.80, 2.82, 2.1, 0.32, "RabbitMQ 异步削峰", size=14, color=INK_WHITE, bold=True)
    add_text(s7, 3.80, 3.22, 2.1, 0.44, "MQ 不可用时自动无缝\n降级为同步直写", size=9.5, color=INK_SECONDARY, line_spacing=1.25)

    # Arrow 2->3
    arr2 = s7.shapes.add_shape(MSO_SHAPE.RIGHT_ARROW, Inches(6.09), Inches(3.00), Inches(0.42), Inches(0.22))
    arr2.fill.solid(); arr2.fill.fore_color.rgb = CYAN; arr2.line.fill.background()

    # Node 3A (MySQL) & 3B (Dead letter)
    add_rect(s7, 6.58, 2.34, 2.68, 0.72, fill_color=BG_DARKER, line_color=CYAN, line_pt=1.1, rounded=True, radius=0.08)
    add_text(s7, 6.72, 2.40, 2.4, 0.28, "MySQL 持久化落库", size=12, color=INK_WHITE, bold=True)
    add_text(s7, 6.72, 2.70, 2.45, 0.28, "user_notification / user_message", size=8.8, color=INK_SECONDARY, font=FONT_NUM)

    add_rect(s7, 6.58, 3.16, 2.68, 0.72, fill_color=BG_DEAD, line_color=CRIMSON, line_pt=1.1, rounded=True, radius=0.08)
    add_text(s7, 6.72, 3.22, 2.4, 0.28, "重试超限 → 毒丸死信隔离", size=12, color=INK_WHITE, bold=True)
    add_text(s7, 6.72, 3.52, 2.45, 0.28, "dm_side_effect_fail 归档防阻塞", size=8.8, color=CRIMSON_LIGHT)

    # Arrow 3->4
    arr3 = s7.shapes.add_shape(MSO_SHAPE.RIGHT_ARROW, Inches(9.34), Inches(2.60), Inches(0.42), Inches(0.22))
    arr3.fill.solid(); arr3.fill.fore_color.rgb = CYAN; arr3.line.fill.background()

    # Node 4 (WebSocket)
    add_rect(s7, 9.84, 2.42, 2.60, 1.38, fill_color=CYAN_DARK, line_color=CYAN, line_pt=1.3, rounded=True, radius=0.08)
    add_text(s7, 9.98, 2.54, 2.35, 0.22, "03 REALTIME DELIVERY", size=8.5, color=CYAN, font=FONT_NUM, bold=True)
    add_text(s7, 9.98, 2.82, 2.35, 0.32, "WebSocket 实时推达", size=14, color=INK_WHITE, bold=True)
    add_text(s7, 9.98, 3.22, 2.35, 0.44, "/ws/notify 握手鉴权\n顶栏铃铛红点实时刷新", size=9.5, color=INK_PRIMARY, line_spacing=1.25)

    # Lower 3 Community Cards
    comms = [
        ("半星评分与楼中楼", "0.5 — 5.0 ★", CRIMSON_DARK, CRIMSON_LIGHT,
         "主评论一人一条支持修改回填，回复支持 root_id + parent_id 无限层级嵌套；like_count 冗余维护配联合主键防重复点赞。",
         ["主评幂等更新", "时间正序楼层", "单接口切换赞"]),
        ("五态追番个人资产", "user_collection", CYAN_DARK, CYAN_LIGHT,
         "完整承接用户在详情页的追番意愿表达，与 Bangumi 社区习惯完全一致；收藏页按状态分类分页检索，形成个人二次元履历。",
         ["在看 doing", "想看 wish", "看过 collect"]),
        ("一对一实时私信", "/chat/:peer", CYAN_DARK, CYAN_LIGHT,
         "会话表采用 user_a < user_b 字典序唯一约束，彻底杜绝重复建会话；冗余最新消息摘要，进入会话自动批量消未读。",
         ["新标签页沉浸聊", "未读计数同步"]),
    ]
    for i, (ct, cb, cbg, cfg, cdesc, chips) in enumerate(comms):
        cx = 0.65 + i * 4.10
        cy = 4.36
        add_rect(s7, cx, cy, 3.84, 2.52, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.05)
        add_text(s7, cx + 0.22, cy + 0.22, 2.2, 0.34, ct, size=16, color=INK_WHITE, bold=True)
        add_pill(s7, cx + 2.48, cy + 0.23, 1.15, 0.26, cb, bg=cbg, fg=cfg, border=BORDER_SUBTLE, size=8.5)
        add_text(s7, cx + 0.22, cy + 0.68, 3.40, 1.18, cdesc, size=11.5, color=INK_SECONDARY, line_spacing=1.42)
        for ci, ch in enumerate(chips):
            add_pill(s7, cx + 0.22 + ci * 1.16, cy + 2.02, 1.08, 0.28, ch, bg=BG_ELEVATED, fg=INK_SECONDARY, border=BORDER_SUBTLE, size=8.5, bold=False)

    # ==========================================================
    # SLIDE 08: INNOVATION — BROWSER VFS AI HOT-RELOAD
    # ==========================================================
    s8 = prs.slides.add_slide(blank)
    set_slide_bg(s8)
    add_fade_transition(s8)
    add_header(s8, "07 / AI INNOVATION", "差异化创新需求：浏览器端 VFS AI 实时热改引擎", 8)

    add_text(s8, 0.65, 1.05, 11.8, 0.50, "让用户用自然语言「现场重塑」网站界面，无定制零开销", size=30, color=INK_WHITE, bold=True)

    # Left: Hi-Fi AI Studio Split Frame
    ax, ay, aw, ah = 0.65, 1.78, 7.25, 5.10
    add_rect(s8, ax, ay, aw, ah, fill_color=BG_DARKER, line_color=BORDER_STRONG, rounded=True, radius=0.03)
    add_rect(s8, ax, ay, aw, 0.36, fill_color=RGBColor(0x14, 0x18, 0x27), line_color=BORDER_SUBTLE)
    for di, dc in enumerate([RGBColor(0xFF, 0x5F, 0x56), RGBColor(0xFF, 0xBD, 0x2E), RGBColor(0x27, 0xC9, 0x3F)]):
        dot = s8.shapes.add_shape(MSO_SHAPE.OVAL, Inches(ax + 0.16 + di * 0.18), Inches(ay + 0.12), Inches(0.11), Inches(0.11))
        dot.fill.solid(); dot.fill.fore_color.rgb = dc; dot.line.fill.background()
    add_text(s8, ax + 1.0, ay + 0.06, 4.4, 0.24, "参考界面 · 浏览器内嵌 VFS AI 实时热改分屏工作台", size=9.5, color=INK_MUTED, align=PP_ALIGN.CENTER)
    add_text(s8, ax + 5.45, ay + 0.06, 1.65, 0.24, "VFS OVERRIDE ACTIVE", size=8.5, color=CYAN, font=FONT_NUM, bold=True, align=PP_ALIGN.RIGHT)

    # Split Left: Live Preview
    add_rect(s8, ax + 0.04, ay + 0.38, 3.75, ah - 0.42, fill_color=RGBColor(0x0C, 0x0F, 0x18))
    add_text(s8, ax + 0.20, ay + 0.56, 2.2, 0.28, "实时预览 · CatalogView.vue", size=11, color=INK_WHITE, bold=True)
    add_pill(s8, ax + 2.40, ay + 0.55, 1.25, 0.24, "热替换生效 (48ms)", bg=CYAN_DARK, fg=CYAN_LIGHT, border=CYAN, size=8)

    add_rect(s8, ax + 0.20, ay + 0.96, 3.45, 3.30, fill_color=BG_SURFACE, line_color=CYAN, line_pt=0.8, rounded=True, radius=0.05)
    add_text(s8, ax + 0.34, ay + 1.10, 3.15, 0.26, "热门番剧网格（已热改为 3 列绯红高亮）", size=9.5, color=INK_SECONDARY)
    demo_cards = [("9.4 ★", "葬送的芙莉莲", CRIMSON), ("9.1 ★", "迷宫饭", CYAN), ("8.8 ★", "药屋少女", BORDER_STRONG)]
    for ci, (sc, cn, ccol) in enumerate(demo_cards):
        cx = ax + 0.34 + ci * 1.08
        add_rect(s8, cx, ay + 1.48, 1.00, 2.52, fill_color=BG_ELEVATED, line_color=ccol, rounded=True, radius=0.06)
        add_pill(s8, cx + 0.10, ay + 1.60, 0.62, 0.24, sc, bg=CRIMSON_DARK if ccol == CRIMSON else BG_DARKER, fg=INK_WHITE, border=ccol, size=8)
        add_text(s8, cx + 0.08, ay + 3.48, 0.84, 0.44, cn, size=9.5, color=INK_PRIMARY, bold=True)

    add_pill(s8, ax + 0.20, ay + 4.44, 1.35, 0.28, "↺ 撤销本次补丁", bg=BG_ELEVATED, fg=INK_SECONDARY, border=BORDER_SUBTLE, size=8.5)
    add_pill(s8, ax + 1.66, ay + 4.44, 1.55, 0.28, "⟲ 一键恢复默认基线", bg=CRIMSON_DARK, fg=CRIMSON_LIGHT, border=CRIMSON, size=8.5)

    # Split Right: AI Chat & Diff
    add_rect(s8, ax + 3.82, ay + 0.38, 3.39, ah - 0.42, fill_color=RGBColor(0x10, 0x14, 0x22))
    add_text(s8, ax + 3.98, ay + 0.56, 3.05, 0.28, "AI 界面助手 · Agent Runtime", size=11, color=CYAN, bold=True)
    # User bubble
    add_rect(s8, ax + 4.24, ay + 0.96, 2.80, 0.68, fill_color=CRIMSON, rounded=True, radius=0.10)
    add_text(s8, ax + 4.36, ay + 1.04, 2.56, 0.54, "把番剧库卡片改成 3 列大海报，并把 9 分以上的评分徽章用绯红色高亮", size=9.5, color=INK_WHITE, line_spacing=1.28)
    # Bot bubble
    add_rect(s8, ax + 3.98, ay + 1.78, 3.06, 0.72, fill_color=BG_ELEVATED, line_color=CYAN, line_pt=0.8, rounded=True, radius=0.08)
    add_text(s8, ax + 4.10, ay + 1.86, 2.82, 0.58, "已定位 /src/views/CatalogView.vue，生成最小化补丁并完成浏览器端动态编译：", size=9.5, color=INK_SECONDARY, line_spacing=1.28)
    # Code Diff
    add_rect(s8, ax + 3.98, ay + 2.66, 3.06, 1.32, fill_color=RGBColor(0x08, 0x0A, 0x10), line_color=BORDER_SUBTLE, rounded=True, radius=0.06)
    add_text(s8, ax + 4.10, ay + 2.78, 2.84, 0.32, "- grid-template-columns: repeat(5, 1fr);", size=8.5, color=CRIMSON_LIGHT, font="Consolas")
    add_text(s8, ax + 4.10, ay + 3.14, 2.84, 0.32, "+ grid-template-columns: repeat(3, 1fr);", size=8.5, color=CYAN_LIGHT, font="Consolas")
    add_text(s8, ax + 4.10, ay + 3.50, 2.84, 0.32, "+ :class=\"score >= 9 ? 'badge-hot' : ''\"", size=8.5, color=CYAN_LIGHT, font="Consolas")
    # Verify badge
    add_pill(s8, ax + 3.98, ay + 4.18, 3.06, 0.42, "✓ VerifyGate 需求自检通过（2/2 项落地）", bg=CYAN_DARK, fg=CYAN_LIGHT, border=CYAN, size=9.5)

    # Right 4 architecture cards
    specs8 = [
        ("零开销路由代理", "withVfsComponent", CYAN,
         "全站 10 个路由视图统一封装；当浏览器缓存中无定制补丁时，直接渲染 Vite 预编译产物，性能零损耗。"),
        ("虚拟文件系统（VFS）隔离", "RUNTIME_LOCKED", INK_SECONDARY,
         "维护基线源码与本地暂存覆盖层，核心安全/鉴权模块列入锁定名单禁止越权篡改，改动仅影响当前浏览器。"),
        ("浏览器端 SFC 动态编译", "runtimeLoader.js", CYAN,
         "内置流式 LLM 客户端（llmClient.js）自动读取目标组件并输出 Patch，实时在浏览器编译 Vue SFC 并热替换。"),
        ("VerifyGate 审计门禁", "可控回滚", CRIMSON,
         "自动拆分用户需求清单并执行落地核验（verifyGate.js），任何异常均可一键撤销或回滚至原始基线。"),
    ]
    for i, (st, sb, scol, sd) in enumerate(specs8):
        sy = 1.78 + i * 1.31
        add_rect(s8, 8.22, sy, 4.46, 1.18, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.06)
        add_text(s8, 8.40, sy + 0.12, 2.45, 0.30, st, size=13.5, color=INK_WHITE, bold=True)
        add_pill(s8, 10.85, sy + 0.12, 1.66, 0.24, sb, bg=BG_ELEVATED, fg=scol, border=BORDER_SUBTLE, size=8.2)
        add_text(s8, 8.40, sy + 0.46, 4.10, 0.66, sd, size=10.5, color=INK_SECONDARY, line_spacing=1.32)

    # ==========================================================
    # SLIDE 09: DATA MODELING & PERFORMANCE BENCHMARKS
    # ==========================================================
    s9 = prs.slides.add_slide(blank)
    set_slide_bg(s9)
    add_fade_transition(s9)
    add_header(s9, "08 / DATA & PERFORMANCE", "数据建模规范与实测性能跃迁", 9)

    add_text(s9, 0.65, 1.05, 11.8, 0.50, "15 张表清晰分域，关键路径实现百倍至千倍级加速", size=30, color=INK_WHITE, bold=True)

    # Left: 2x2 Schema Clusters
    clusters = [
        ("番剧元数据域", "4 张表", CRIMSON, ["bgm_subject", "bgm_anime", "bgm_anime_tag", "bgm_tag_stat"], "当季/全量冷热分离 + 反向索引与物化统计"),
        ("播放与源规则域", "2 张表", CYAN, ["source_rule", "user_play_history"], "三模采集规则配置 + 一人一番唯一续播快照"),
        ("社区互动与资产域", "4 张表", CRIMSON, ["user", "user_collection", "user_comment", "user_comment_like"], "五态追番、半星楼中楼评论与联合主键幂等赞"),
        ("消息通知与兜底域", "4+1 张表", CYAN, ["user_notification", "user_conversation", "user_message", "dm_side_effect_fail"], "实时通知落库、字典序会话与毒丸死信隔离"),
    ]
    for i, (ct, cnt, ccol, tbls, cnote) in enumerate(clusters):
        col = i % 2
        row = i // 2
        cx = 0.65 + col * 2.95
        cy = 1.80 + row * 2.60
        add_rect(s9, cx, cy, 2.78, 2.40, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.05)
        add_text(s9, cx + 0.16, cy + 0.16, 1.85, 0.30, ct, size=13, color=INK_WHITE, bold=True)
        add_pill(s9, cx + 1.98, cy + 0.16, 0.68, 0.24, cnt, bg=CRIMSON_DARK if ccol == CRIMSON else CYAN_DARK, fg=ccol, border=BORDER_SUBTLE, size=8)
        for ti, tname in enumerate(tbls):
            ty = cy + 0.58 + ti * 0.33
            add_pill(s9, cx + 0.16, ty, 2.46, 0.26, tname, bg=BG_ELEVATED, fg=INK_PRIMARY, border=BORDER_SUBTLE, size=8.5, bold=False)
        add_text(s9, cx + 0.16, cy + 1.96, 2.46, 0.38, cnote, size=9, color=INK_MUTED, line_spacing=1.22)

    # Right: Performance Benchmarks Panel
    px, py, pw, ph = 6.72, 1.80, 5.96, 5.00
    add_rect(s9, px, py, pw, ph, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.05)
    add_text(s9, px + 0.30, py + 0.22, 5.4, 0.34, "真实工程性能压榨与瓶颈突破记录", size=16, color=INK_WHITE, bold=True)
    add_text(s9, px + 0.30, py + 0.56, 5.4, 0.26, "来自生产建表注释与上线实录的一手实测数据", size=10.5, color=INK_MUTED)

    benches = [
        ("分类栏 TopN 标签统计", "2,200× 提速", "递归拆逗号", "440 ms", 1.00, "物化表直读", "0.2 ms", 0.03),
        ("单标签番剧计数检索", "32.5× 提速", "FIND_IN_SET", "13 ms", 0.76, "覆盖索引", "0.4 ms", 0.05),
        ("带 Token 接口容器内响应", "530× 提速", "DNS 超时", "3,710 ms", 1.00, "Full 编排", "7 ms", 0.03),
    ]
    for i, (bname, bgain, l1, v1, w1, l2, v2, w2) in enumerate(benches):
        by = py + 1.06 + i * 1.28
        if i > 0:
            add_rect(s9, px + 0.30, by - 0.10, pw - 0.60, 0.01, fill_color=BORDER_SUBTLE)
        add_text(s9, px + 0.30, by, 3.4, 0.32, bname, size=13.5, color=INK_WHITE, bold=True)
        add_text(s9, px + 3.80, by - 0.04, 1.86, 0.36, bgain, size=18, color=CYAN, font=FONT_NUM, bold=True, align=PP_ALIGN.RIGHT)

        bar_max_w = 3.55
        # Old bar
        add_text(s9, px + 0.30, by + 0.42, 1.00, 0.24, l1, size=9.5, color=INK_MUTED)
        add_rect(s9, px + 1.32, by + 0.48, bar_max_w, 0.12, fill_color=RGBColor(0x1E, 0x22, 0x33), rounded=True, radius=0.4)
        add_rect(s9, px + 1.32, by + 0.48, bar_max_w * w1, 0.12, fill_color=CRIMSON, rounded=True, radius=0.4)
        add_text(s9, px + 4.94, by + 0.42, 0.72, 0.24, v1, size=9.5, color=CRIMSON_LIGHT, font=FONT_NUM, bold=True, align=PP_ALIGN.RIGHT)

        # New bar
        add_text(s9, px + 0.30, by + 0.74, 1.00, 0.24, l2, size=9.5, color=CYAN, bold=True)
        add_rect(s9, px + 1.32, by + 0.80, bar_max_w, 0.12, fill_color=RGBColor(0x1E, 0x22, 0x33), rounded=True, radius=0.4)
        add_rect(s9, px + 1.32, by + 0.80, max(0.14, bar_max_w * w2), 0.12, fill_color=CYAN, rounded=True, radius=0.4)
        add_text(s9, px + 4.94, by + 0.74, 0.72, 0.24, v2, size=9.5, color=CYAN, font=FONT_NUM, bold=True, align=PP_ALIGN.RIGHT)

    # ==========================================================
    # SLIDE 10: NFR, RESILIENCE & ROADMAP (FINALE)
    # ==========================================================
    s10 = prs.slides.add_slide(blank)
    set_slide_bg(s10)
    add_fade_transition(s10)
    add_header(s10, "09 / RESILIENCE & ROADMAP", "非功能需求、高可用降级与演进规划", 10)

    add_text(s10, 0.65, 1.05, 11.8, 0.50, "生于工程实践：安全、可降级、轻量可复制的生产标准", size=30, color=INK_WHITE, bold=True)

    # Top 3 NFR pillars
    nfrs = [
        ("SECURITY & COMPLIANCE", "纵深安全与鉴权防线", CRIMSON, [
            "JWT 密钥强制 Base64 ≥32 字节启动校验",
            "Access 15m + Refresh 7d 轮换机制防重放",
            "登出即时写黑名单，旧凭证立刻失效",
            "防火墙仅放行 8081，数据库端口零暴露",
        ]),
        ("GRACEFUL DEGRADATION", "中间件可选弹性降级", CYAN, [
            "Redis 宕机或未启时：目录计数直查 MySQL",
            "RabbitMQ 不可用时：通知与进度同步直写",
            "精简模式 3 容器即可在 2C2G 低配主机运行",
            "完整模式（--profile full）一键全异步加速",
        ]),
        ("CLOUD-NATIVE OPS", "多环境容器分层交付", CRIMSON, [
            "多阶段 Dockerfile 构建，非 root 安全运行",
            "基础层 / localdb / prod / fastweb 灵活叠加",
            "阿里云 ACR 镜像分发，JVM 堆内存精准限额",
            "静态热更挂载（fastweb）秒级前端发版",
        ]),
    ]
    for i, (nk, nt, ncol, nlist) in enumerate(nfrs):
        nx = 0.65 + i * 4.10
        ny = 1.76
        add_rect(s10, nx, ny, 3.84, 2.38, fill_color=BG_SURFACE, line_color=BORDER_SUBTLE, rounded=True, radius=0.05)
        add_text(s10, nx + 0.22, ny + 0.18, 3.4, 0.22, nk, size=8.5, color=ncol, font=FONT_NUM, bold=True)
        add_text(s10, nx + 0.22, ny + 0.44, 3.4, 0.34, nt, size=16, color=INK_WHITE, bold=True)
        add_bullets(s10, nx + 0.22, ny + 0.86, 3.42, 1.40, nlist, size=10.5, color=INK_SECONDARY, bullet_color=ncol, space_after=5)

    # Bottom Roadmap Banner
    add_rect(s10, 0.65, 4.40, 12.03, 2.52, fill_color=BG_ELEVATED, line_color=BORDER_STRONG, rounded=True, radius=0.05)
    add_pill(s10, 0.90, 4.64, 1.35, 0.28, "NEXT HORIZON", bg=CRIMSON_DARK, fg=CRIMSON_LIGHT, border=CRIMSON, size=8.5)
    add_text(s10, 2.38, 4.62, 4.8, 0.36, "下一阶段产品演进路线图", size=17, color=INK_WHITE, bold=True)
    add_text(s10, 7.60, 4.68, 4.8, 0.26, "ANIMATION WEBSITE · DEMAND ANALYSIS COMPLETE", size=9.5, color=INK_MUTED, font=FONT_NUM, align=PP_ALIGN.RIGHT)

    phases = [
        ("PHASE 01 · 体验深化", "弹幕互动与多端 PWA 适配", CRIMSON,
         "基于现有 WebSocket 通道扩展时间轴弹幕，优化移动端手势播放与离线追番清单体验。"),
        ("PHASE 02 · 智能发现", "个性化推荐与 AI 追番顾问", CYAN,
         "结合用户五态收藏与半星评分历史，利用标签共现矩阵与大模型提供精准「相似番剧」推荐。"),
        ("PHASE 03 · 生态开放", "源规则可视化市场与 VFS 分享", INK_WHITE,
         "支持站长可视化调试与导入导出 source_rule，允许用户分享并一键应用精选 AI 界面主题补丁。"),
    ]
    for i, (ptag, ptitle, pcol, pdesc) in enumerate(phases):
        px = 0.90 + i * 3.92
        py = 5.20
        add_rect(s10, px, py, 3.60, 0.02, fill_color=BORDER_STRONG)
        dot = s10.shapes.add_shape(MSO_SHAPE.OVAL, Inches(px), Inches(py - 0.05), Inches(0.12), Inches(0.12))
        dot.fill.solid(); dot.fill.fore_color.rgb = pcol; dot.line.fill.background()
        add_text(s10, px, py + 0.16, 3.60, 0.24, ptag, size=9, color=INK_MUTED, font=FONT_NUM, bold=True)
        add_text(s10, px, py + 0.42, 3.60, 0.34, ptitle, size=14.5, color=INK_WHITE, bold=True)
        add_text(s10, px, py + 0.80, 3.60, 0.72, pdesc, size=10.5, color=INK_SECONDARY, line_spacing=1.35)

    prs.save(str(OUT_PPTX))
    print(f"SUCCESS: Saved {OUT_PPTX} ({OUT_PPTX.stat().st_size / 1024:.1f} KB, {len(prs.slides)} slides)")


if __name__ == "__main__":
    build()
