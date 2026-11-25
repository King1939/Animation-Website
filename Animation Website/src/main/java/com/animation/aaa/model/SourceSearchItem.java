package com.animation.aaa.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 视频源搜索结果项：某个规则下搜到的一条番剧（名称 + 详情页地址）。
 * 聚合搜索时附带 ruleId / ruleName，前端据此决定后续用哪条规则解析分集。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SourceSearchItem {

    /** 规则 id */
    private Long ruleId;
    /** 规则名（资源站名） */
    private String ruleName;
    /** 番剧名称（资源站标题） */
    private String name;
    /** 详情页地址（已归一为绝对地址） */
    private String url;

    public SourceSearchItem(String name, String url) {
        this.name = name;
        this.url = url;
    }
}
