package com.animation.aaa.model;

import java.util.List;

/**
 * 当季番剧分页结果（page 从 1 起）。
 *
 * @param total 总条数
 * @param page  当前页码
 * @param size  每页条数
 * @param list  当前页数据
 */
public record BgmPage(int total, int page, int size, List<BgmItem> list) {
}
