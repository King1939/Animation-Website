package com.animation.aaa.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 视频源规则的对外摘要：只有 id 与名字。
 * 前端按源分页时先拿它画出切换按钮，再用 id 逐页懒加载搜索结果。
 * 不能直接返回 SourceRule：里面带 api_headers（可能有鉴权 token）和站点的选择器配置。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SourceRuleBrief {

    /** 规则 id */
    private Long id;
    /** 资源站名（按钮文案） */
    private String name;
}
