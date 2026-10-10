package com.ontoiq.llm;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从 LLM 原始输出中抽取第一条可执行 SELECT：
 * 剥离 markdown 围栏与前后缀解释文字，截取首个 SELECT/WITH 语句。
 * 传统管线的 SQL 不经此校验不得进入执行器。
 *
 */
public final class SqlExtractor {

    /** 围栏代码块（```sql ... ``` 或 ``` ... ```） */
    private static final Pattern FENCE = Pattern.compile("(?is)```(?:sql)?\\s*(.*?)```");

    private SqlExtractor() {
    }

    /** 抽取失败返回 null（含完全不含 SELECT 的情况） */
    public static String extract(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        String source = content;
        Matcher fence = FENCE.matcher(content);
        if (fence.find()) {
            source = fence.group(1);
        }
        int startIdx = findStatementStart(source);
        if (startIdx < 0) {
            return null;
        }
        int endIdx = findStatementEnd(source, startIdx);
        String sql = source.substring(startIdx, endIdx).trim();
        if (sql.endsWith(";")) {
            sql = sql.substring(0, sql.length() - 1).trim();
        }
        return sql.isEmpty() ? null : sql;
    }

    /**
     * 在文本中定位首个处于有效语法位置（非注释、非字符串字面量）的 SELECT 或 WITH 关键字
     */
    private static int findStatementStart(String text) {
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;

        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            char next = (i + 1 < len) ? text.charAt(i + 1) : '\0';

            if (inLineComment) {
                if (c == '\n' || c == '\r') {
                    inLineComment = false;
                }
                continue;
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                }
                continue;
            }
            if (inSingleQuote) {
                if (c == '\\') {
                    i++;
                } else if (c == '\'') {
                    if (next == '\'') {
                        i++;
                    } else {
                        inSingleQuote = false;
                    }
                }
                continue;
            }
            if (inDoubleQuote) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    if (next == '"') {
                        i++;
                    } else {
                        inDoubleQuote = false;
                    }
                }
                continue;
            }

            if (c == '#' || (c == '-' && next == '-')) {
                inLineComment = true;
                if (c == '-') {
                    i++;
                }
                continue;
            }
            if (c == '/' && next == '*') {
                inBlockComment = true;
                i++;
                continue;
            }
            if (c == '\'') {
                inSingleQuote = true;
                continue;
            }
            if (c == '"') {
                inDoubleQuote = true;
                continue;
            }

            boolean prevIsWord = (i > 0 && isWordChar(text.charAt(i - 1)));
            if (!prevIsWord) {
                if (text.regionMatches(true, i, "select", 0, 6) && (i + 6 >= len || !isWordChar(text.charAt(i + 6)))) {
                    return i;
                }
                if (text.regionMatches(true, i, "with", 0, 4) && (i + 4 >= len || !isWordChar(text.charAt(i + 4)))) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /**
     * 从起始位置扫描，寻找语句结束分号（忽略字符串字面量和注释中的分号）。
     * 若未找到分号，则截取至末尾。
     */
    private static int findStatementEnd(String text, int start) {
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;

        int len = text.length();
        for (int i = start; i < len; i++) {
            char c = text.charAt(i);
            char next = (i + 1 < len) ? text.charAt(i + 1) : '\0';

            if (inLineComment) {
                if (c == '\n' || c == '\r') {
                    inLineComment = false;
                }
                continue;
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                }
                continue;
            }
            if (inSingleQuote) {
                if (c == '\\') {
                    i++;
                } else if (c == '\'') {
                    if (next == '\'') {
                        i++;
                    } else {
                        inSingleQuote = false;
                    }
                }
                continue;
            }
            if (inDoubleQuote) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    if (next == '"') {
                        i++;
                    } else {
                        inDoubleQuote = false;
                    }
                }
                continue;
            }

            if (c == '#' || (c == '-' && next == '-')) {
                inLineComment = true;
                if (c == '-') {
                    i++;
                }
            } else if (c == '/' && next == '*') {
                inBlockComment = true;
                i++;
            } else if (c == '\'') {
                inSingleQuote = true;
            } else if (c == '"') {
                inDoubleQuote = true;
            } else if (c == ';') {
                return i;
            }
        }
        return len;
    }
}
