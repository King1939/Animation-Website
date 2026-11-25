package com.animation.aaa.model;

import java.util.List;

/**
 * 首页当季番剧按“更新星期”分栏的一组。
 *
 * @param weekday 更新日 1-7（周一~周日）；0 表示未标注星期（归入"其他"）
 * @param label   中文星期标签，如 "周一"；未标注为 "其他"
 * @param items   该星期更新的番剧列表（已按热度倒序）
 */
public record WeekdayGroup(int weekday, String label, List<BgmItem> items) {
}
