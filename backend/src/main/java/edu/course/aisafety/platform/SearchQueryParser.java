package edu.course.aisafety.platform;

import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 解析用户描述中的年份和关键词，不依赖数据库与模型服务。 */
final class SearchQueryParser {
    private SearchQueryParser() {}

    private static final Pattern EXPLICIT_YEAR = Pattern.compile("(?<!\\d)(19\\d{2}|20\\d{2})(?:年)?");
    private static final Pattern ASCII_TOKEN = Pattern.compile("[A-Za-z][A-Za-z0-9._+\\-]{1,}");
    private static final String[] NARRATIVE_SPLIT = {
        "把车", "开进", "驶入", "导致", "造成", "引发", "发生", "出现", "涉及", "由于", "因为",
        "通过", "使用", "利用", "受到", "进行", "把", "被", "将", "使", "让", "在", "向", "对"
    };
    private static final Set<String> STOP_WORDS = Set.of(
        "请问", "帮我找", "帮我查", "我想找", "我想查", "有一个", "有个", "那个", "这起", "这件", "相关", "有关",
        "引发的", "导致的", "发生的", "事件", "事故", "有哪些", "是什么", "情况", "前年", "去年", "今年"
    );
    private static final Map<String,List<String>> DOMAIN_SYNONYMS = Map.of(
        "导航助手", List.of("导航应用", "导航软件", "导航系统", "GPS", "navigation app"),
        "自动驾驶", List.of("辅助驾驶", "self-driving", "autonomous driving", "driver assistance"),
        "虚假信息", List.of("误导", "错误信息", "misinformation", "disinformation")
    );

    static DateRange resolveDates(String query, LocalDate today) {
        int year = -1;
        if (query.contains("前年")) year = today.getYear() - 2;
        else if (query.contains("去年") || query.contains("上一年")) year = today.getYear() - 1;
        else if (query.contains("今年") || query.contains("本年")) year = today.getYear();
        else {
            Matcher matcher = EXPLICIT_YEAR.matcher(query);
            if (matcher.find()) year = Integer.parseInt(matcher.group(1));
        }
        if (year < 1900 || year > today.getYear() + 1) return new DateRange(null, null);
        LocalDate from = LocalDate.of(year, 1, 1);
        return new DateRange(from, from.plusYears(1));
    }

    /** 本地分词：优先抽取领域词、英文产品名与短语义片段，避免整句长中文直接做 locate 导致本地零召回。 */
    static List<String> localTerms(String query) {
        String base = query;
        for (String stop : STOP_WORDS) base = base.replace(stop, " ");
        // 年份交给 resolveDates 处理，避免年份数字参与正文匹配和评分。
        base = EXPLICIT_YEAR.matcher(base).replaceAll(" ").strip();

        var domainKeys = new ArrayList<String>();
        var firstSynonyms = new ArrayList<String>();
        for (var entry : DOMAIN_SYNONYMS.entrySet()) {
            if (query.contains(entry.getKey())) {
                domainKeys.add(entry.getKey());
                if (!entry.getValue().isEmpty()) firstSynonyms.add(entry.getValue().get(0));
            }
        }

        var ascii = new ArrayList<String>();
        Matcher am = ASCII_TOKEN.matcher(base);
        while (am.find()) ascii.add(am.group());

        String hanOnly = base.replaceAll("[A-Za-z0-9._+\\-]+", " ");
        String splitRegex = String.join("|", Arrays.stream(NARRATIVE_SPLIT).map(Pattern::quote).toList());
        var anchors = new ArrayList<String>();
        anchors.addAll(domainKeys);
        anchors.addAll(ascii);

        var shortPieces = new ArrayList<String>();
        var longPieces = new ArrayList<String>();
        for (String piece : hanOnly.split(splitRegex)) {
            String clean = piece.replaceAll("[^\\p{IsHan}]+", "");
            if (clean.length() < 2) continue;
            boolean coveredByAnchor = anchors.stream().anyMatch(clean::contains);
            if (coveredByAnchor) continue;
            if (clean.length() <= 8) shortPieces.add(clean);
            else longPieces.add(clean);
        }
        shortPieces.sort((a, b) -> Integer.compare(b.length(), a.length()));

        // 最终只取前四个有效词。按插入顺序去重，让领域词和产品名优先于拆出的中文片段。
        var result = new LinkedHashSet<String>();
        result.addAll(domainKeys);
        result.addAll(ascii);
        result.addAll(firstSynonyms);
        result.addAll(shortPieces);
        // 窗口宽度为 4、步长为 3，保留一个重叠字符，减少切分边界对连续词组的影响。
        for (String lp : longPieces) {
            for (int i = 0; i + 4 <= lp.length(); i += 3) result.add(lp.substring(i, i + 4));
        }
        var terms = result.stream().filter(s -> s.length() >= 2 && s.length() <= 40).limit(4).toList();
        if (!terms.isEmpty()) return terms;
        String fallback = base.replaceAll("[^\\p{IsHan}A-Za-z0-9]+", "").strip();
        return fallback.length() >= 2 ? List.of(fallback.substring(0, Math.min(12, fallback.length()))) : List.of();
    }

    /** 明确的发生日期区间，结束日期不包含在检索范围内。 */
    record DateRange(LocalDate from, LocalDate toExclusive) {
        Map<String, Object> asMap() {
            if (from == null) return Map.of();
            return Map.of("from", from.toString(), "toExclusive", toExclusive.toString());
        }
    }
}
