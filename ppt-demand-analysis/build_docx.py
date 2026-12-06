# -*- coding: utf-8 -*-
"""
动漫之家（Animation Website）— 需求分析 HTML 演示讲述文稿生成器
格式：按页标注「每页讲什么 + 详略标签 + 现场交互提示」，严格控制口播总字数在 1000 字以内。
"""

from pathlib import Path
from docx import Document
from docx.shared import Pt, RGBColor, Inches
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml import OxmlElement, parse_xml
from docx.oxml.ns import qn, nsdecls

BASE_DIR = Path(__file__).resolve().parent
OUT_DOCX = BASE_DIR / "动漫之家-需求分析讲述文稿.docx"

SLIDES_SCRIPT = [
    {
        "page": "Slide 01 · 封面",
        "tag": "开场 · 约 20 秒",
        "action": "按 F 全屏演示，微动鼠标展示封面景深视差",
        "speech": (
            "各位老师、同学大家好。今天我汇报的是「动漫之家」网站的需求分析。"
            "它是一个集番剧目录发现、多源聚合播放、实时社区互动以及 AI 界面热改于一体的一站式二次元平台。"
        ),
    },
    {
        "page": "Slide 02 · 项目背景与核心痛点",
        "tag": "重点精讲 · 约 35 秒",
        "action": "配合右侧 4 条痛点由上至下逐条引导",
        "speech": (
            "先看需求背景。目前追番用户普遍面临四重割裂：查新番排期、找可用片源、写评论聊同好往往要跨三五个网站，"
            "而且单一源站容易失效、换源后进度丢失，前端样式也完全固化。"
            "因此，我们的核心产品愿景就是打通「发现—播放—社交—定制」的完整闭环。"
        ),
    },
    {
        "page": "Slide 03 · 目标用户画像与旅程",
        "tag": "重点精讲 · 约 30 秒",
        "action": "可按 L 键开启聚光灯依次聚焦三类角色",
        "speech": (
            "围绕这一愿景，我们锁定三类核心用户：一是重度追番党，最看重周更日历和稳定的断点续播；"
            "二是社区同好，希望沉淀追番记录、打分写评并及时收到回复；"
            "三是自部署站长，要求低配主机易部署、新增视频源不改代码。"
        ),
    },
    {
        "page": "Slide 04 · 系统功能全景蓝图",
        "tag": "重点精讲 · 约 25 秒",
        "action": "总览 2×3 六大业务域后直接切入核心需求细讲",
        "speech": (
            "基于用户旅程，系统规划了六大核心业务域，涵盖番剧目录、多源播放、评分追番、实时通知私信、用户安全中心，以及特色的前端 AI 热改模块。"
            "下面我重点拆解最核心的四个功能需求。"
        ),
    },
    {
        "page": "Slide 05 · 核心需求一：番剧发现与目录体系",
        "tag": "重点精讲 · 约 35 秒",
        "action": "现场点击左侧「科幻机战 / 奇幻冒险」标签演示动态筛选",
        "speech": (
            "第一是番剧目录需求。系统接入 Bangumi 元数据，采用当季周更表与 2.9 万部全量目录冷热分离设计，"
            "支持空库自愈全量拉取和定时秒级增量同步；并通过标签反向索引与物化统计，确保用户在海量目录中毫秒级完成多维筛选。"
        ),
    },
    {
        "page": "Slide 06 · 核心需求二：多源聚合播放与续播",
        "tag": "重点精讲 · 约 35 秒",
        "action": "现场依次点击左侧 STEP 01–04，联动右侧播放器状态栏",
        "speech": (
            "第二是播放需求。为解决单源失效，我们设计了规则表驱动的解析引擎，兼容 XPath、API 与 MacCMS 三种模式，加源无需改代码；"
            "配合批量探活与多线路切换、流式反代防跨域，以及每 5 秒上报一次快照进度，真正做到换源不断片。"
        ),
    },
    {
        "page": "Slide 07 · 核心需求三：社区互动与实时通知",
        "tag": "重点精讲 · 约 35 秒",
        "action": "现场点击右上角「⚡ 模拟楼中楼回复推送」，演示数据包流转与红点 +1",
        "speech": (
            "第三是社区闭环需求。系统提供半星精度评分、无限层级楼中楼回复、五态追番管理和一对一私信。"
            "所有互动事件既落库防丢失，又通过 WebSocket 实时推送未读红点，确保在线即时触达、离线零遗漏。"
        ),
    },
    {
        "page": "Slide 08 · 创新需求：浏览器端 VFS AI 热改",
        "tag": "重点精讲 · 约 35 秒",
        "action": "现场点击「指令 B：单列榜单模式」和「一键恢复默认基线」演示实时热改",
        "speech": (
            "第四是差异化创新需求。我们在前端内置了虚拟文件系统与 AI 助手，用户可直接用自然语言定制当前页面布局，"
            "浏览器端实时编译热替换；无定制时零性能开销，且内置门禁校验与一键回滚，安全可控。"
        ),
    },
    {
        "page": "Slide 09 · 数据建模与性能跃迁",
        "tag": "略讲 / 可快速跳过 · 约 10 秒",
        "action": "展示条形图展开即可，偏后端工程细节不展开",
        "speech": (
            "这一页偏底层工程实现，快速带过：后端共划分 15 张核心表支撑上述业务，关键标签检索已优化至毫秒级。"
        ),
    },
    {
        "page": "Slide 10 · 非功能需求与演进路线",
        "tag": "略讲收尾 · 约 20 秒",
        "action": "停留在终页致谢",
        "speech": (
            "最后总结非功能需求：系统采用双 Token 轮换保障安全，支持 Redis 与 RabbitMQ 故障自动降级，2 核 2G 即可容器化运行；"
            "后续将迭代时间轴弹幕与个性化推荐。汇报完毕，谢谢大家！"
        ),
    },
]


def set_cell_shading(cell, fill_hex):
    tcPr = cell._tc.get_or_add_tcPr()
    shd = parse_xml(f'<w:shd {nsdecls("w")} w:fill="{fill_hex}"/>')
    tcPr.append(shd)


def set_cell_margins(cell, top=100, bottom=100, left=140, right=140):
    tcPr = cell._tc.get_or_add_tcPr()
    tcMar = OxmlElement("w:tcMar")
    for m, val in [("top", top), ("bottom", bottom), ("left", left), ("right", right)]:
        node = OxmlElement(f"w:{m}")
        node.set(qn("w:w"), str(val))
        node.set(qn("w:type"), "dxa")
        tcMar.append(node)
    tcPr.append(tcMar)


def build():
    doc = Document()

    # Page setup (A4, comfortable reading margins)
    for section in doc.sections:
        section.top_margin = Inches(0.75)
        section.bottom_margin = Inches(0.75)
        section.left_margin = Inches(0.8)
        section.right_margin = Inches(0.8)

    # Default font: Microsoft YaHei
    style = doc.styles["Normal"]
    style.font.name = "Microsoft YaHei"
    style.element.rPr.rFonts.set(qn("w:eastAsia"), "Microsoft YaHei")
    style.font.size = Pt(10.5)
    style.font.color.rgb = RGBColor(0x1F, 0x24, 0x33)

    # Compute exact speech character count (excluding whitespace)
    total_chars = sum(len(s["speech"].replace(" ", "").replace("\n", "")) for s in SLIDES_SCRIPT)

    # Title
    p_title = doc.add_paragraph()
    p_title.alignment = WD_ALIGN_PARAGRAPH.LEFT
    p_title.paragraph_format.space_after = Pt(4)
    r_title = p_title.add_run("动漫之家（Animation Website）需求分析讲述文稿")
    r_title.bold = True
    r_title.font.size = Pt(18)
    r_title.font.color.rgb = RGBColor(0x11, 0x14, 0x1F)

    # Meta summary bar
    p_meta = doc.add_paragraph()
    p_meta.paragraph_format.space_after = Pt(12)
    r_meta = p_meta.add_run(
        f"配套演示：ppt-demand-analysis/index.html（全屏按 F，聚光灯按 L）   |   "
        f"纯口播总字数：{total_chars} 字（≤1000字）   |   建议总时长：约 3.5–4 分钟"
    )
    r_meta.font.size = Pt(9.5)
    r_meta.font.color.rgb = RGBColor(0x5A, 0x62, 0x7A)

    # Structured 2-column table: Left = Slide & pacing/action, Right = Spoken script
    table = doc.add_table(rows=1, cols=2)
    table.autofit = False
    table.style = "Table Grid"

    # Header row
    hdr = table.rows[0].cells
    hdr[0].width = Inches(2.25)
    hdr[1].width = Inches(4.45)
    for cell, text in zip(hdr, ["页码与节奏 / 交互提示", "口播讲述内容"]):
        set_cell_shading(cell, "11141F")
        set_cell_margins(cell, top=110, bottom=110, left=140, right=140)
        p = cell.paragraphs[0]
        p.paragraph_format.space_before = Pt(0)
        p.paragraph_format.space_after = Pt(0)
        r = p.add_run(text)
        r.bold = True
        r.font.size = Pt(10.5)
        r.font.color.rgb = RGBColor(0xFF, 0xFF, 0xFF)

    for idx, item in enumerate(SLIDES_SCRIPT):
        row = table.add_row().cells
        row[0].width = Inches(2.25)
        row[1].width = Inches(4.45)

        is_skip = "略讲" in item["tag"]
        bg_left = "F7F8FC" if not is_skip else "F2F3F7"
        bg_right = "FFFFFF" if not is_skip else "FAFBFD"
        set_cell_shading(row[0], bg_left)
        set_cell_shading(row[1], bg_right)
        set_cell_margins(row[0], top=95, bottom=95, left=130, right=120)
        set_cell_margins(row[1], top=95, bottom=95, left=140, right=140)

        # Left cell: Page title + tag + interaction cue
        p0 = row[0].paragraphs[0]
        p0.paragraph_format.space_after = Pt(3)
        r_pg = p0.add_run(item["page"])
        r_pg.bold = True
        r_pg.font.size = Pt(10)
        r_pg.font.color.rgb = RGBColor(0x11, 0x14, 0x1F)

        p1 = row[0].add_paragraph()
        p1.paragraph_format.space_after = Pt(3)
        r_tag = p1.add_run(f"【{item['tag']}】")
        r_tag.bold = True
        r_tag.font.size = Pt(9)
        r_tag.font.color.rgb = RGBColor(0x7C, 0x85, 0xA2) if is_skip else RGBColor(0xE0, 0x24, 0x45)

        p2 = row[0].add_paragraph()
        p2.paragraph_format.space_after = Pt(0)
        r_act = p2.add_run(f"操作：{item['action']}")
        r_act.font.size = Pt(8.5)
        r_act.font.color.rgb = RGBColor(0x55, 0x60, 0x7A)

        # Right cell: Spoken script
        ps = row[1].paragraphs[0]
        ps.paragraph_format.space_after = Pt(0)
        ps.paragraph_format.line_spacing = 1.35
        r_sp = ps.add_run(item["speech"])
        r_sp.font.size = Pt(10.5)
        r_sp.font.color.rgb = RGBColor(0x4B, 0x52, 0x66) if is_skip else RGBColor(0x18, 0x1C, 0x29)

    doc.save(str(OUT_DOCX))
    print(f"SUCCESS: Saved {OUT_DOCX} ({OUT_DOCX.stat().st_size / 1024:.1f} KB) | Total spoken chars: {total_chars}")


if __name__ == "__main__":
    build()
