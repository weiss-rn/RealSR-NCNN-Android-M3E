package com.tumuyan.ncnn.realsr;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Shell命令安全处理工具类
 * 提供防止命令注入的参数转义功能
 */
public class ShellUtils {

    /** 一个 shell 参数的原文区间与解析后的字面值。 */
    private static final class Arg {
        final int start;
        final int end;
        final String value;

        Arg(int start, int end, String value) {
            this.start = start;
            this.end = end;
            this.value = value;
        }
    }

    /** shell 控制操作符，作为独立的参数边界。 */
    private static boolean isOperator(char c) {
        return c == ';' || c == '|' || c == '&' || c == '<' || c == '>' || c == '(' || c == ')';
    }

    /**
     * 按 shell 语法解析出所有参数：支持单/双引号、引号内外的反斜杠转义，
     * 并把 ; | & < > ( ) 视为参数边界。返回原文区间，便于无损改写。
     */
    private static List<Arg> parseArguments(String command) {
        List<Arg> args = new ArrayList<>();
        if (command == null) return args;
        final int n = command.length();
        int i = 0;
        while (i < n) {
            char c = command.charAt(i);
            if (Character.isWhitespace(c) || isOperator(c)) {
                i++;
                continue;
            }
            int start = i;
            StringBuilder token = new StringBuilder();
            while (i < n) {
                c = command.charAt(i);
                if (Character.isWhitespace(c) || isOperator(c)) break;
                if (c == '\\') {
                    // 未加引号时的反斜杠转义：把下一个字符按字面量并入参数值。
                    if (i + 1 < n) {
                        token.append(command.charAt(i + 1));
                        i += 2;
                    } else {
                        token.append(c);
                        i++;
                    }
                } else if (c == '\'' || c == '"') {
                    char quote = c;
                    i++;
                    while (i < n && command.charAt(i) != quote) {
                        if (quote == '"' && command.charAt(i) == '\\' && i + 1 < n) {
                            char next = command.charAt(i + 1);
                            // 双引号内反斜杠只在 $ ` " \ 换行 前有转义作用；
                            // 其余情况（如 \.）反斜杠本身是字面量，必须保留。
                            if (next == '$' || next == '`' || next == '"' || next == '\\' || next == '\n') {
                                token.append(next);
                                i += 2;
                            } else {
                                token.append('\\');
                                i++;
                            }
                        } else {
                            token.append(command.charAt(i));
                            i++;
                        }
                    }
                    if (i < n) i++; // 跳过闭合引号
                } else {
                    token.append(c);
                    i++;
                }
            }
            args.add(new Arg(start, i, token.toString()));
        }
        return args;
    }

    /** 按 shell 操作符分段，返回每段的参数值；用于区分输入先于输出。 */
    public static List<List<String>> getArgumentGroups(String command) {
        List<List<String>> groups = new ArrayList<>();
        if (command == null) return groups;
        List<String> current = new ArrayList<>();
        int i = 0;
        while (i < command.length()) {
            char c = command.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (isOperator(c)) {
                if (!current.isEmpty()) {
                    groups.add(current);
                    current = new ArrayList<>();
                }
                while (i < command.length() && isOperator(command.charAt(i))) i++;
                continue;
            }
            int start = i;
            StringBuilder token = new StringBuilder();
            while (i < command.length()) {
                c = command.charAt(i);
                if (Character.isWhitespace(c) || isOperator(c)) break;
                if (c == '\\') {
                    if (i + 1 < command.length()) {
                        token.append(command.charAt(i + 1));
                        i += 2;
                    } else {
                        token.append(c);
                        i++;
                    }
                } else if (c == '\'' || c == '"') {
                    char quote = c;
                    i++;
                    while (i < command.length() && command.charAt(i) != quote) {
                        if (quote == '"' && command.charAt(i) == '\\' && i + 1 < command.length()) {
                            char next = command.charAt(i + 1);
                            if (next == '$' || next == '`' || next == '"' || next == '\\' || next == '\n') {
                                token.append(next);
                                i += 2;
                            } else {
                                token.append('\\');
                                i++;
                            }
                        } else {
                            token.append(command.charAt(i));
                            i++;
                        }
                    }
                    if (i < command.length()) i++;
                } else {
                    token.append(c);
                    i++;
                }
            }
            if (i > start) current.add(token.toString());
        }
        if (!current.isEmpty()) groups.add(current);
        return groups;
    }

    /** 返回每个参数解析后的字面值（去掉引号与转义），供调用方做语义判断。 */
    public static List<String> getArgumentValues(String command) {
        List<String> values = new ArrayList<>();
        for (Arg a : parseArguments(command)) {
            values.add(a.value);
        }
        return values;
    }

    /** command 中是否存在字面值恰好等于 value 的参数。 */
    public static boolean containsArgumentValue(String command, String value) {
        for (Arg a : parseArguments(command)) {
            if (a.value.equals(value)) return true;
        }
        return false;
    }

    /**
     * 按 shell 语法逐个解析参数，只有参数值（去掉引号/转义后）与 placeholder 完全相等才替换。
     * 因此既能处理 -i "input.png" / input\.png 这类占位符，也不会误伤带引号模型路径中
     * 恰好包含 output.png 的子串，并且 ; | & 等操作符边界后的 output.png; 也能被替换。
     */
    public static String replaceArgumentValue(String command, String placeholder, String replacement) {
        if (command == null || placeholder == null) {
            return command;
        }
        final String value = replacement == null ? "" : replacement;
        List<Arg> args = parseArguments(command);
        StringBuilder out = new StringBuilder(command.length());
        int cursor = 0;
        for (Arg a : args) {
            out.append(command, cursor, a.start);
            if (a.value.equals(placeholder)) {
                out.append(value);
            } else {
                out.append(command, a.start, a.end);
            }
            cursor = a.end;
        }
        out.append(command, cursor, command.length());
        return out.toString();
    }

    /**
     * 不含空格或 shell 元字符的参数无需加引号。保持普通路径原样，
     * 可避免下游基于正则的模型名/倍率解析被引号干扰。
     */
    private static final Pattern SAFE_ARGUMENT = Pattern.compile("[A-Za-z0-9_./:+,=@-]+");

    public static String escapeShellArgumentIfNeeded(String arg) {
        if (arg == null || arg.isEmpty() || !SAFE_ARGUMENT.matcher(arg).matches()) {
            return escapeShellArgument(arg);
        }
        return arg;
    }

    /**
     * 安全地转义单个Shell参数（核心方法）
     *
     * 使用单引号包裹 + 内部单引号转义技术：
     * - 单引号 '...' 内的所有字符都是字面意义
     * - 内部单引号通过 '\'' 模式转义（结束+转义+重新开始）
     */
    public static String escapeShellArgument(String arg) {
        if (arg == null || arg.isEmpty()) {
            return "''";
        }

        StringBuilder sb = new StringBuilder("'");
        for (int i = 0; i < arg.length(); i++) {
            char c = arg.charAt(i);
            if (c == '\'') {
                sb.append("'\\''");  // 结束单引号 + 转义单引号 + 开始单引号
            } else {
                sb.append(c);
            }
        }
        sb.append("'");

        return sb.toString();
    }
}
