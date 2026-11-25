package com.animation.aaa.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 播放线路：一条线路包含若干集，用两个平行数组表示。
 * urls：每集对应的页面地址或直链；names：每集显示名（如「第01集」）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SourceRoad {

    /** 线路名（如「线路1」「超清」） */
    private String name;
    /** 每集地址，顺序与 names 对应 */
    private List<String> urls;
    /** 每集显示名 */
    private List<String> names;
}
