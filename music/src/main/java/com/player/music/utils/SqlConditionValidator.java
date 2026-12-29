package com.player.music.utils;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 大模型生成的 WHERE 条件校验（只读白名单）。
 * <p>
 * 规则与 FastAPI 项目 common/services/llm_service.py 的 validate_sql_condition 一致：
 * 禁止分号/注释/写操作/危险函数，FROM、JOIN 后面的表必须是音乐相关表。
 */
public final class SqlConditionValidator {

    /** sql_condition 长度上限 */
    private static final int MAX_CONDITION_LENGTH = 2000;

    /** 允许出现的表（严格白名单，不再放行 music* 前缀） */
    private static final List<String> ALLOWED_TABLES = List.of(
            "music", "music_like", "music_favorite_list", "music_favorite_directory",
            "music_category", "music_category_relation", "music_record",
            "music_play_stat", "music_user_play_stat",
            "music_category_play_stat", "music_user_category_play_stat");

    /**
     * 禁止出现的关键字（只允许只读查询）。
     * <p>
     * 注意：按「整词」匹配（\b 边界），且会先去掉字符串字面量再检查：
     * <ul>
     *   <li>create_time / update_time / is_deleted 这类列名不会被误伤（create 后面是 _ 不算词边界）</li>
     *   <li>LIKE '%Call Me%' 这种字面量里的单词也不会被误伤</li>
     *   <li>UNION 整词一律禁止（之前只禁 "union select"，union all select 能绕过）</li>
     * </ul>
     */
    private static final List<String> FORBIDDEN_KEYWORDS = List.of(
            "insert", "update", "delete", "drop", "truncate", "alter", "create", "replace", "rename",
            "grant", "revoke", "load_file", "outfile", "dumpfile", "information_schema",
            "procedure", "call", "handler", "union", "into", "lock", "set", "use", "show", "do",
            "sleep", "benchmark");

    private static final List<Pattern> FORBIDDEN_KEYWORD_PATTERNS = FORBIDDEN_KEYWORDS.stream()
            .map(k -> Pattern.compile("\\b" + Pattern.quote(k) + "\\b", Pattern.CASE_INSENSITIVE))
            .toList();

    /** 字符串字面量（做关键字检查前先剥掉） */
    private static final Pattern STRING_LITERAL_PATTERN = Pattern.compile("'[^']*'|\"[^\"]*\"");

    /** 系统库访问 */
    private static final Pattern SCHEMA_PATTERN = Pattern.compile(
            "\\b(information_schema|performance_schema|mysql|sys)\\s*\\.", Pattern.CASE_INSENSITIVE);

    /** INTO OUTFILE / DUMPFILE */
    private static final Pattern OUTFILE_PATTERN = Pattern.compile(
            "\\binto\\s+(outfile|dumpfile)\\b", Pattern.CASE_INSENSITIVE);

    /** 系统函数 / 变量（时间盲注等） */
    private static final Pattern FUNCTION_PATTERN = Pattern.compile(
            "@@|\\b(user|version|database|schema|load_file)\\s*\\(", Pattern.CASE_INSENSITIVE);

    private static final Pattern TABLE_PATTERN =
            Pattern.compile("\\b(?:from|join)\\s+([A-Za-z_][A-Za-z0-9_]*)", Pattern.CASE_INSENSITIVE);

    private SqlConditionValidator() {
    }

    /**
     * 校验查询条件。
     *
     * @param condition 大模型生成的 WHERE 条件
     * @return null 表示通过；否则返回不通过的原因
     */
    public static String validate(String condition) {
        if (condition == null || condition.trim().isEmpty()) {
            return "查询条件为空";
        }

        String cond = condition.trim();
        if (cond.length() > MAX_CONDITION_LENGTH) {
            return "查询条件过长（>" + MAX_CONDITION_LENGTH + " 字符）";
        }

        // 去掉绑定占位符后再做词法检查
        String probe = cond.replace(":keyword", " ").replace(":userId", " ").replace(":user_id", " ");
        if (probe.contains(";")) {
            return "查询条件里不允许出现分号";
        }
        if (probe.contains("--") || probe.contains("/*") || probe.contains("#")) {
            return "查询条件里不允许出现注释";
        }

        String lowered = probe.toLowerCase(Locale.ROOT);
        // 先剥掉字符串字面量（LIKE '%Call Me%' 这类内容不是 SQL 关键字），再做整词检查
        String bare = STRING_LITERAL_PATTERN.matcher(lowered).replaceAll("''");
        for (int i = 0; i < FORBIDDEN_KEYWORDS.size(); i++) {
            if (FORBIDDEN_KEYWORD_PATTERNS.get(i).matcher(bare).find()) {
                return "查询条件里不允许出现 "
                        + FORBIDDEN_KEYWORDS.get(i).toUpperCase(Locale.ROOT) + " 等写操作/危险函数";
            }
        }
        if (SCHEMA_PATTERN.matcher(bare).find()) {
            return "查询条件里不允许出现系统库";
        }
        if (OUTFILE_PATTERN.matcher(bare).find()) {
            return "查询条件里不允许出现 INTO OUTFILE";
        }
        if (FUNCTION_PATTERN.matcher(bare).find()) {
            return "查询条件里不允许出现系统函数";
        }

        Matcher matcher = TABLE_PATTERN.matcher(lowered);
        while (matcher.find()) {
            String table = matcher.group(1);
            if (!ALLOWED_TABLES.contains(table)) {
                return "查询条件里不允许访问表 " + table;
            }
        }
        return null;
    }

    /**
     * 把大模型可能生成的旧式占位符统一成 MyBatis 的 #{keyword}。
     * <p>
     * 大模型按提示词输出 :keyword / :user_id，这里转换成 MyBatis 参数占位符，
     * 这样条件本身走 ${} 拼接（需先通过 {@link #validate(String)}），值仍走 #{} 预编译绑定。
     */
    public static String toMybatisCondition(String condition) {
        if (condition == null) {
            return "";
        }
        String cond = condition;
        // 旧式占位符（agent 早期版本可能产出）
        cond = cond.replace("'%%s%%'", "#{keyword}").replace("\"%%s%%\"", "#{keyword}").replace("%%s%%", "#{keyword}");
        cond = cond.replace("'%s'", "#{keyword}").replace("\"%s\"", "#{keyword}").replace("%s", "#{keyword}");
        // 标准占位符
        cond = cond.replace(":keyword", "#{keyword}");
        cond = cond.replace(":user_id", "#{userId}");
        cond = cond.replace(":userId", "#{userId}");
        return cond.trim();
    }
}
