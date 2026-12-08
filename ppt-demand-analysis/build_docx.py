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
            "各位老师、同学大家好。今天我汇报的是「动漫之家」网站的系统需求分析。"
            "它是一个集番剧目录发现、多源聚合播放、实时社区互动以及对话式 AI 界面定制于一体的一站式二次元内容平台。"
        ),
    },
    {
        "page": "Slide 02 · 项目背景与核心痛点",
        "tag": "重点精讲 · 约 35 秒",
        "action": "配合右侧 4 条痛点由上至下逐条引导",
        "speech": (
            "先看业务背景与用户痛点。目前追番用户普遍面临四重体验割裂：查新番排期、找可用片源、写评价聊同好往往要跨三五个平台，"
            "而且单一源站容易失效、换源后进度丢失，页面样式也完全固化。"
            "因此，我们的核心愿景就是打通「发现—播放—社交—定制」的完整闭环。"
        ),
    },
    {
        "page": "Slide 03 · 目标用户画像与旅程",
        "tag": "重点精讲 · 约 30 秒",
        "action": "可按 L 键开启聚光灯依次聚焦三类角色",
        "speech": (
            "围绕这一愿景，我们明确了三类核心用户：一是重度追番观众，最看重周更日历和稳定的断点续播；"
            "二是社区同好，希望沉淀追番履历、打分写评并及时收到回复；"
            "三是自部署站长，期望低配置易部署、新增视频源无需改代码。"
        ),
    },
    {
        "page": "Slide 04 · 系统功能全景蓝图",
        "tag": "重点精讲 · 约 25 秒",
        "action": "总览 2×3 六大功能域后直接进入核心需求细讲",
        "speech": (
            "基于用户旅程，系统划分了六大业务功能域，涵盖番剧目录、多源播放、评分追番、实时通知私信、账号安全中心，以及创新的对话式 AI 界面定制。"
            "下面我重点拆解最核心的四项业务需求。"
        ),
    },
    {
        "page": "Slide 05 · 核心需求一：番剧发现与目录体系",
        "tag": "重点精讲 · 约 35 秒",
        "action": "现场点击左侧「科幻机战 / 奇幻冒险」标签演示动态筛选",
        "speech": (
            "第一是番剧目录需求。首页聚焦当季新番的周更排期与热度榜，番剧库承载 2.9 万部历史全量条目，满足追新与补番双重诉求；"
            "系统需自动完成新番增量同步，并支持按热门题材标签毫秒级筛选与详情按需补全。"
        ),
    },
    {
        "page": "Slide 06 · 核心需求二：多源聚合播放与续播",
        "tag": "重点精讲 · 约 35 秒",
        "action": "现场依次点击左侧 STEP 01–04，联动右侧播放器状态栏",
        "speech": (
            "第二是播放需求。为解决单源易失效问题，系统需支持通过配置规则灵活接入多个视频源，免改代码即可扩展；"
            "同时自动检测线路可用性、支持多线路秒切与沉浸式高清播放，并高频记录秒级进度快照，做到换源不断片。"
        ),
    },
    {
        "page": "Slide 07 · 核心需求三：社区互动与实时通知",
        "tag": "重点精讲 · 约 35 秒",
        "action": "现场点击右上角「⚡ 模拟楼中楼回复推送」，演示数据包流转与红点 +1",
        "speech": (
            "第三是社区闭环需求。支持半星精度评分、无限层级楼中楼回复、五态追番管理与一对一唯一私信会话。"
            "在消息流转上，要求在线时顶栏红点即时提醒，离线时消息完整留存，异常消息自动隔离，保障社交零遗漏。"
        ),
    },
    {
        "page": "Slide 08 · 创新需求：对话式 AI 界面定制",
        "tag": "重点精讲 · 约 35 秒",
        "action": "现场点击「指令 B：单列榜单模式」和「一键恢复默认样式」演示实时定制",
        "speech": (
            "第四是差异化创新需求。用户无需懂编程，直接用自然语言就能现场定制页面布局与高亮风格，即时预览生效；"
            "未定制用户保持零负担，且改动仅限本地隔离，核心权限区锁定保护，支持自动核验与一键还原。"
        ),
    },
    {
        "page": "Slide 09 · 非功能需求与演进规划",
        "tag": "略讲收尾 · 约 25 秒",
        "action": "停留在终页致谢",
        "speech": (
            "最后是质量标准与演进规划：在非功能层面，明确了毫秒级响应、密码与会话安全、单源及组件异常平滑降级与轻量部署要求；"
            "后续将向时间轴弹幕、个性化选番推荐和定制方案共享演进。汇报完毕，谢谢大家！"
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
