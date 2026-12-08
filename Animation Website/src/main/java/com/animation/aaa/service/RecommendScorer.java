package com.animation.aaa.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 推荐打分器：纯函数实现，不依赖 Spring / 数据库，便于单元测试。
 *
 * <p>打分流程：
 * <ol>
 *   <li>信号权重：收藏状态 × 近度衰减；播放历史 = 2.0 × 进度系数 × 近度衰减；</li>
 *   <li>标签画像：每条番的有效标签按 1/√n 分摊权重，再做 L2 归一化；</li>
 *   <li>内容分：候选标签在画像上的加权和 / √(候选标签数)，对候选集 min-max 归一化；</li>
 *   <li>协同分：同好共现次数归一化；质量先验：评分 + 热度；</li>
 *   <li>有协同信号：0.55 × content + 0.30 × cf + 0.15 × q；
 *       无协同信号：0.70 × content + 0.30 × q（权重重归一化，CF 缺席不拖低分）；</li>
 *   <li>多样性：按主标签分组轮询，同一标签最多 3 条。</li>
 * </ol>
 *
 * 方法：
 *   collectionWeight：收藏信号权重（含近度衰减，dropped 为负）
 *   historyWeight：播放历史权重（进度 × 近度）
 *   mergeWeight：同一部番同时出现在收藏与历史时的合并权重
 *   recencyFactor：0.5^(天数/半衰期)，带下限
 *   buildProfile：标签画像（L2 归一化）
 *   topTags：画像主标签（正权重、倒序、限量）
 *   quality：质量先验
 *   score：内容 + 协同 + 质量打分
 *   diversify：主标签多样性轮询
 */
public final class RecommendScorer {

    /** 画像最多保留的标签数（用于召回） */
    public static final int PROFILE_LIMIT = 12;
    /** 同一主标签最多进入候选池的条数 */
    public static final int PER_TAG_CAP = 3;

    private static final double COLLECT_HALF_LIFE_DAYS = 120;
    private static final double HISTORY_HALF_LIFE_DAYS = 60;
    private static final double COLLECT_RECENCY_FLOOR = 0.55;
    private static final double HISTORY_RECENCY_FLOOR = 0.4;
    /** 没有 df 数据的标签使用的默认 IDF（画像里的负向标签通常拿不到 df） */
    private static final double DEFAULT_IDF = 2.0;
    private static final double SECONDS_PER_DAY = 86_400.0;

    private RecommendScorer() {
    }

    /**
     * 一条用户信号：番剧 id + 已算好的权重 + 有效题材标签。
     */
    public record Signal(int subjectId, double weight, List<String> tags) {
    }

    /**
     * 一个候选番剧：卡片字段 + 有效题材标签 + 命中标签数 + 原始协同分。
     */
    public record Candidate(Integer id, String name, String nameCn, String cover,
                            Double ratingScore, Integer ratingTotal, List<String> tags,
                            int matched, double cfRaw) {
    }

    /**
     * 打分结果：内容 / 协同 / 质量三个分量与最终分；contentPart、cfPart 是乘过权重的贡献，
     * 用来判断推荐理由该走「标签」还是「同好」。
     */
    public record Scored(Candidate candidate, String mainTag, double content, double cf,
                         double quality, double score, double contentPart, double cfPart) {
    }

    /**
     * 收藏信号权重：collect 3.0 / doing 2.6 / wish 1.6 / hold 1.0 / dropped −2.5，
     * 再乘收藏近度系数（半衰期 120 天，下限 0.55）。
     */
    public static double collectionWeight(String status, long ageSeconds) {
        double base = switch (status == null ? "" : status) {
            case "collect" -> 3.0;
            case "doing" -> 2.6;
            case "wish" -> 1.6;
            case "hold" -> 1.0;
            case "dropped" -> -2.5;
            default -> 0.0;
        };
        if (base == 0.0) {
            return 0.0;
        }
        return base * recencyFactor(ageSeconds / SECONDS_PER_DAY,
                COLLECT_HALF_LIFE_DAYS, COLLECT_RECENCY_FLOOR);
    }

    /**
     * 播放历史权重：2.0 × 进度系数 × 近度系数（半衰期 60 天，下限 0.4）。
     * 进度系数：有总时长时按 position/duration 并夹在 0.1~1.0；未知时长用 0.35。
     * 点开即走（position &lt; 60s 且 duration &gt; 300s）再 × 0.25。
     */
    public static double historyWeight(int positionSeconds, int durationSeconds, long ageSeconds) {
        double progress;
        if (durationSeconds > 0) {
            progress = clamp(positionSeconds / (double) durationSeconds, 0.1, 1.0);
        } else {
            progress = 0.35;
        }
        if (positionSeconds < 60 && durationSeconds > 300) {
            progress *= 0.25;
        }
        return 2.0 * progress * recencyFactor(ageSeconds / SECONDS_PER_DAY,
                HISTORY_HALF_LIFE_DAYS, HISTORY_RECENCY_FLOOR);
    }

    /** 同一部番同时出现在收藏与历史：w = max(a,b) + 0.5 × min(a,b)（叠加但不重复放大） */
    public static double mergeWeight(double a, double b) {
        return Math.max(a, b) + 0.5 * Math.min(a, b);
    }

    /** 近度系数：0.5^(天数/半衰期)，不低于 floor（老记录不会归零） */
    public static double recencyFactor(double ageDays, double halfLifeDays, double floor) {
        if (halfLifeDays <= 0) {
            return 1.0;
        }
        double factor = Math.pow(0.5, Math.max(0.0, ageDays) / halfLifeDays);
        return Math.max(floor, factor);
    }

    /**
     * 构建标签画像：每条信号的有效标签按 1/√(标签数) 分摊权重后累加，最后做 L2 归一化。
     * dropped 的番权重为负，会把它共享的标签权重压下去（而不是简单忽略）。
     */
    public static Map<String, Double> buildProfile(List<Signal> signals) {
        Map<String, Double> profile = new HashMap<>();
        if (signals == null) {
            return profile;
        }
        for (Signal s : signals) {
            if (s == null || s.tags() == null || s.tags().isEmpty() || s.weight() == 0.0) {
                continue;
            }
            double share = s.weight() / Math.sqrt(s.tags().size());
            for (String tag : s.tags()) {
                if (tag == null || tag.isBlank()) {
                    continue;
                }
                profile.merge(tag, share, Double::sum);
            }
        }
        double norm = Math.sqrt(profile.values().stream().mapToDouble(v -> v * v).sum());
        if (norm > 0) {
            profile.replaceAll((k, v) -> v / norm);
        }
        return profile;
    }

    /** 画像主标签：只取正权重，按权重倒序，最多 limit 个（同权重按标签名稳定排序） */
    public static List<String> topTags(Map<String, Double> profile, int limit) {
        if (profile == null || profile.isEmpty() || limit <= 0) {
            return List.of();
        }
        return profile.entrySet().stream()
                .filter(e -> e.getValue() != null && e.getValue() > 0)
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(limit)
                .map(Map.Entry::getKey)
                .toList();
    }

    /** 质量先验：0.7 × 评分归一 + 0.3 × 热度归一 */
    public static double quality(Double ratingScore, Integer ratingTotal) {
        double score = ratingScore == null ? 0.0 : clamp((ratingScore - 5.0) / 5.0, 0.0, 1.0);
        int total = ratingTotal == null ? 0 : Math.max(0, ratingTotal);
        double popularity = clamp(Math.log10(total + 1) / 5.0, 0.0, 1.0);
        return 0.7 * score + 0.3 * popularity;
    }

    /**
     * 给候选集打分并倒序返回。
     *
     * @param candidates 候选（已按召回顺序）
     * @param profile    标签画像（含正负权重）
     * @param tagDf      画像标签的文档频率（缺失的标签用默认 IDF）
     * @param corpusSize 语料条数（算 IDF 用）
     */
    public static List<Scored> score(List<Candidate> candidates, Map<String, Double> profile,
                                     Map<String, Integer> tagDf, int corpusSize) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        Map<String, Double> safeProfile = profile == null ? Map.of() : profile;

        double[] rawContent = new double[candidates.size()];
        double minContent = Double.POSITIVE_INFINITY;
        double maxContent = Double.NEGATIVE_INFINITY;
        double maxCf = 0.0;
        for (int i = 0; i < candidates.size(); i++) {
            Candidate c = candidates.get(i);
            double content = contentScore(c.tags(), safeProfile, tagDf, corpusSize);
            rawContent[i] = content;
            minContent = Math.min(minContent, content);
            maxContent = Math.max(maxContent, content);
            maxCf = Math.max(maxCf, c.cfRaw());
        }
        boolean hasCf = maxCf > 0;
        double range = maxContent - minContent;

        List<Scored> scored = new ArrayList<>(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            Candidate c = candidates.get(i);
            double content = range > 1e-9 ? (rawContent[i] - minContent) / range : 0.5;
            double cf = hasCf ? Math.max(0.0, c.cfRaw()) / maxCf : 0.0;
            double q = quality(c.ratingScore(), c.ratingTotal());

            double contentPart;
            double cfPart;
            if (hasCf) {
                contentPart = 0.55 * content;
                cfPart = 0.30 * cf;
            } else {
                // CF 缺席：按内容/质量重新归一化，避免整体分数被压到 0
                contentPart = 0.70 * content;
                cfPart = 0.0;
            }
            double finalScore = contentPart + cfPart + (hasCf ? 0.15 : 0.30) * q;
            scored.add(new Scored(c, mainTag(c.tags(), safeProfile, tagDf, corpusSize),
                    content, cf, q, finalScore, contentPart, cfPart));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed()
                .thenComparing(s -> s.candidate().id() == null ? Integer.MAX_VALUE : s.candidate().id()));
        return scored;
    }

    /**
     * 多样性出池：按主标签分组轮询，同一标签最多 PER_TAG_CAP 条，凑满 limit 为止。
     * 组顺序 = 组内最佳分的出现顺序（分数高的话题先出）。
     */
    public static List<Scored> diversify(List<Scored> scored, int limit) {
        if (scored == null || scored.isEmpty() || limit <= 0) {
            return List.of();
        }
        Map<String, Deque<Scored>> groups = new LinkedHashMap<>();
        for (Scored s : scored) {
            String tag = (s.mainTag() == null || s.mainTag().isBlank()) ? "其他" : s.mainTag();
            groups.computeIfAbsent(tag, k -> new ArrayDeque<>()).add(s);
        }
        List<Scored> picked = new ArrayList<>(Math.min(limit, scored.size()));
        Map<String, Integer> used = new HashMap<>();
        boolean progressed = true;
        while (picked.size() < limit && progressed) {
            progressed = false;
            for (Map.Entry<String, Deque<Scored>> group : groups.entrySet()) {
                if (picked.size() >= limit) {
                    break;
                }
                String tag = group.getKey();
                if (used.getOrDefault(tag, 0) >= PER_TAG_CAP) {
                    continue;
                }
                Scored next = group.getValue().poll();
                if (next == null) {
                    continue;
                }
                picked.add(next);
                used.merge(tag, 1, Integer::sum);
                progressed = true;
            }
        }
        return picked;
    }

    /** 内容分：Σ v[t] × idf(t) / √(有效标签数)；负权重标签会拉低候选分 */
    private static double contentScore(List<String> tags, Map<String, Double> profile,
                                       Map<String, Integer> tagDf, int corpusSize) {
        if (tags == null || tags.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (String tag : tags) {
            Double weight = profile.get(tag);
            if (weight == null) {
                continue;
            }
            sum += weight * idf(tag, tagDf, corpusSize);
        }
        return sum / Math.sqrt(tags.size());
    }

    /** 主标签 = 内容贡献最大的正权重标签；没有命中则归入「其他」 */
    private static String mainTag(List<String> tags, Map<String, Double> profile,
                                  Map<String, Integer> tagDf, int corpusSize) {
        String best = null;
        double bestValue = Double.NEGATIVE_INFINITY;
        if (tags == null) {
            return "其他";
        }
        for (String tag : tags) {
            Double weight = profile.get(tag);
            if (weight == null || weight <= 0) {
                continue;
            }
            double value = weight * idf(tag, tagDf, corpusSize);
            if (value > bestValue) {
                bestValue = value;
                best = tag;
            }
        }
        return best == null ? "其他" : best;
    }

    /** IDF = log(1 + 语料条数 / df)；df 缺失时用默认值（负向标签通常不查 df） */
    static double idf(String tag, Map<String, Integer> tagDf, int corpusSize) {
        int df = tagDf == null ? 0 : tagDf.getOrDefault(tag, 0);
        if (df <= 0) {
            return DEFAULT_IDF;
        }
        return Math.log1p(corpusSize / (double) df);
    }

    private static double clamp(double value, double min, double max) {
        return Math.min(max, Math.max(min, value));
    }
}
