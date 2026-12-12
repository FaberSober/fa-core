package com.faber.core.utils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * SQL utils
 * @author xu.pengfei
 * @date 2022/11/28 14:33
 */
public class SqlUtils {

    /**
     * 读取版本SQL，并展开SQL*Plus风格的独立行 @@parts/file.sql 引用。
     * 子文件相对当前资源定位，支持classpath/JAR；先完整加载再执行，避免缺文件时部分建表。
     * 入口文件仍是唯一版本，调用方对展开后的正文计算校验和。
     */
    public static String readSqlScript(Resource resource) throws IOException {
        return readSqlScript(resource, new HashSet<>(), 0);
    }

    private static String readSqlScript(Resource resource, Set<String> included, int depth) throws IOException {
        if (depth > 32) throw new IOException("SQL引用层级过深：" + resource.getDescription());
        String sql;
        try (var input = resource.getInputStream()) {
            sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        Matcher matcher = Pattern.compile("(?m)^@@([^\\r\\n]*)").matcher(sql);
        StringBuffer expanded = new StringBuffer();
        while (matcher.find()) {
            String path = matcher.group(1).trim();
            if (!path.matches("[A-Za-z0-9_./-]+\\.sql") || path.startsWith("/")
                    || java.util.Arrays.asList(path.split("/")).contains("..")) {
                throw new IOException("非法SQL相对引用：" + path);
            }
            Resource child = resource.createRelative(path);
            if (!included.add(child.getURL().toExternalForm())) {
                throw new IOException("SQL文件重复引用或循环引用：" + path);
            }
            matcher.appendReplacement(expanded, Matcher.quoteReplacement(readSqlScript(child, included, depth + 1)));
        }
        matcher.appendTail(expanded);
        return expanded.toString();
    }

    /**
     * LIKE查询替换特殊字符
     * @param value
     * @return
     */
    public static String filterLikeValue(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    /**
     * 执行sql脚本
     *
     * @param sql
     * @throws SQLException
     */
    public static void executeSql(Connection conn, String sql) throws SQLException {
        conn.setAutoCommit(true);
        try (Statement statement = conn.createStatement()) {
            for (String sqlStatement : splitSqlStatements(sql)) {
                validateUpgradeSqlSafety(sqlStatement);
                statement.execute(sqlStatement);
            }
        }
    }

    static List<String> splitSqlStatements(String sql) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        String dollarQuote = null;
        String delimiter = ";";
        boolean singleQuoted = false;
        boolean doubleQuoted = false;
        boolean lineComment = false;
        boolean blockComment = false;

        for (int index = 0; index < sql.length(); index++) {
            char currentChar = sql.charAt(index);
            char nextChar = index + 1 < sql.length() ? sql.charAt(index + 1) : '\0';

            if (lineComment) {
                current.append(currentChar);
                if (currentChar == '\n' || currentChar == '\r') {
                    lineComment = false;
                }
                continue;
            }
            if (blockComment) {
                current.append(currentChar);
                if (currentChar == '*' && nextChar == '/') {
                    current.append(nextChar);
                    index++;
                    blockComment = false;
                }
                continue;
            }
            if (dollarQuote != null) {
                if (sql.startsWith(dollarQuote, index)) {
                    current.append(dollarQuote);
                    index += dollarQuote.length() - 1;
                    dollarQuote = null;
                } else {
                    current.append(currentChar);
                }
                continue;
            }
            if (singleQuoted) {
                current.append(currentChar);
                if (currentChar == '\\' && index + 1 < sql.length()) {
                    current.append(nextChar);
                    index++;
                } else if (currentChar == '\'' && nextChar == '\'') {
                    current.append(nextChar);
                    index++;
                } else if (currentChar == '\'') {
                    singleQuoted = false;
                }
                continue;
            }
            if (doubleQuoted) {
                current.append(currentChar);
                if (currentChar == '"' && nextChar == '"') {
                    current.append(nextChar);
                    index++;
                } else if (currentChar == '"') {
                    doubleQuoted = false;
                }
                continue;
            }

            // DELIMITER 是 MySQL 客户端指令，只控制脚本分句，不发送给 JDBC。
            if ((index == 0 || sql.charAt(index - 1) == '\n') && sql.regionMatches(true, index, "DELIMITER ", 0, 10)) {
                int end = sql.indexOf('\n', index);
                if (end < 0) end = sql.length();
                delimiter = sql.substring(index + 10, end).trim();
                if (delimiter.isEmpty() || !stripLeadingComments(current.toString()).isBlank()) {
                    throw new IllegalArgumentException("无效的 DELIMITER 指令");
                }
                index = end;
                continue;
            }
            if (!";".equals(delimiter) && sql.startsWith(delimiter, index)) {
                addStatement(statements, current);
                index += delimiter.length() - 1;
                continue;
            }

            if (currentChar == '-' && nextChar == '-') {
                current.append(currentChar).append(nextChar);
                index++;
                lineComment = true;
            } else if (currentChar == '/' && nextChar == '*') {
                current.append(currentChar).append(nextChar);
                index++;
                blockComment = true;
            } else if (currentChar == '\'') {
                current.append(currentChar);
                singleQuoted = true;
            } else if (currentChar == '"') {
                current.append(currentChar);
                doubleQuoted = true;
            } else if (currentChar == '$') {
                String quote = findDollarQuote(sql, index);
                if (quote == null) {
                    current.append(currentChar);
                } else {
                    current.append(quote);
                    index += quote.length() - 1;
                    dollarQuote = quote;
                }
            } else if (currentChar == ';' && ";".equals(delimiter)) {
                if (isOraclePlSqlBlock(current)) {
                    current.append(currentChar);
                } else {
                    if (isOraclePlSqlStatement(current)) {
                        current.append(currentChar);
                    }
                    addStatement(statements, current);
                }
            } else {
                current.append(currentChar);
            }
        }
        addStatement(statements, current);
        return statements;
    }

    static void validateUpgradeSqlSafety(String sqlStatement) {
        List<String> keywords = extractLeadingKeywords(sqlStatement, 4);
        if (keywords.isEmpty()) {
            return;
        }
        if ("TRUNCATE".equals(keywords.get(0))) {
            throw forbiddenDestructiveDdl("TRUNCATE");
        }
        if (!"DROP".equals(keywords.get(0))) {
            return;
        }

        int objectTypeIndex = 1;
        if (keywords.size() >= 3 && "IF".equals(keywords.get(1)) && "EXISTS".equals(keywords.get(2))) {
            objectTypeIndex = 3;
        }
        if (keywords.size() > objectTypeIndex
                && ("TABLE".equals(keywords.get(objectTypeIndex))
                || "SCHEMA".equals(keywords.get(objectTypeIndex)))) {
            throw forbiddenDestructiveDdl("DROP " + keywords.get(objectTypeIndex));
        }
    }

    private static IllegalArgumentException forbiddenDestructiveDdl(String operation) {
        return new IllegalArgumentException("升级SQL禁止执行破坏性DDL：" + operation);
    }

    private static List<String> extractLeadingKeywords(String sql, int maxKeywords) {
        List<String> keywords = new ArrayList<>(maxKeywords);
        String dollarQuote = null;
        boolean singleQuoted = false;
        boolean doubleQuoted = false;
        boolean lineComment = false;
        boolean blockComment = false;

        for (int index = 0; index < sql.length() && keywords.size() < maxKeywords; index++) {
            char currentChar = sql.charAt(index);
            char nextChar = index + 1 < sql.length() ? sql.charAt(index + 1) : '\0';

            if (lineComment) {
                if (currentChar == '\n' || currentChar == '\r') {
                    lineComment = false;
                }
                continue;
            }
            if (blockComment) {
                if (currentChar == '*' && nextChar == '/') {
                    index++;
                    blockComment = false;
                }
                continue;
            }
            if (dollarQuote != null) {
                if (sql.startsWith(dollarQuote, index)) {
                    index += dollarQuote.length() - 1;
                    dollarQuote = null;
                }
                continue;
            }
            if (singleQuoted) {
                if (currentChar == '\\' && index + 1 < sql.length()) {
                    index++;
                } else if (currentChar == '\'' && nextChar == '\'') {
                    index++;
                } else if (currentChar == '\'') {
                    singleQuoted = false;
                }
                continue;
            }
            if (doubleQuoted) {
                if (currentChar == '"' && nextChar == '"') {
                    index++;
                } else if (currentChar == '"') {
                    doubleQuoted = false;
                }
                continue;
            }

            if (currentChar == '-' && nextChar == '-') {
                index++;
                lineComment = true;
            } else if (currentChar == '/' && nextChar == '*') {
                index++;
                blockComment = true;
            } else if (currentChar == '\'') {
                singleQuoted = true;
            } else if (currentChar == '"') {
                doubleQuoted = true;
            } else if (currentChar == '$') {
                String quote = findDollarQuote(sql, index);
                if (quote != null) {
                    index += quote.length() - 1;
                    dollarQuote = quote;
                }
            } else if (Character.isLetter(currentChar)) {
                int keywordEnd = index + 1;
                while (keywordEnd < sql.length()) {
                    char keywordChar = sql.charAt(keywordEnd);
                    if (!(Character.isLetterOrDigit(keywordChar) || keywordChar == '_')) {
                        break;
                    }
                    keywordEnd++;
                }
                keywords.add(sql.substring(index, keywordEnd).toUpperCase());
                index = keywordEnd - 1;
            }
        }
        return keywords;
    }

    private static String findDollarQuote(String sql, int startIndex) {
        int endIndex = sql.indexOf('$', startIndex + 1);
        if (endIndex < 0) {
            return null;
        }
        for (int index = startIndex + 1; index < endIndex; index++) {
            char quoteChar = sql.charAt(index);
            if (!(Character.isLetterOrDigit(quoteChar) || quoteChar == '_')) {
                return null;
            }
        }
        return sql.substring(startIndex, endIndex + 1);
    }

    private static void addStatement(List<String> statements, StringBuilder current) {
        String statement = current.toString().trim();
        if (!statement.isEmpty()) {
            statements.add(statement);
        }
        current.setLength(0);
    }

    private static boolean isOraclePlSqlBlock(StringBuilder current) {
        return isOraclePlSqlStatement(current) && !current.toString().trim().toUpperCase().endsWith("END");
    }

    private static boolean isOraclePlSqlStatement(StringBuilder current) {
        String statement = stripLeadingComments(current.toString()).toUpperCase();
        return statement.startsWith("BEGIN ")
                || statement.startsWith("DECLARE ")
                || statement.startsWith("CREATE OR REPLACE TRIGGER ");
    }

    private static String stripLeadingComments(String sql) {
        String statement = sql.trim();
        while (statement.startsWith("--") || statement.startsWith("/*")) {
            if (statement.startsWith("--")) {
                int lineEnd = statement.indexOf('\n');
                statement = lineEnd < 0 ? "" : statement.substring(lineEnd + 1).trim();
            } else {
                int commentEnd = statement.indexOf("*/");
                statement = commentEnd < 0 ? "" : statement.substring(commentEnd + 2).trim();
            }
        }
        return statement;
    }

}
