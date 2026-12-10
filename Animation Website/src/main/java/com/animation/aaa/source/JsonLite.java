package com.animation.aaa.source;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 读取工具，只为 maccms 采集接口服务（避免额外引入 JSON 依赖）。
 * 只做两件事：定位顶层数组，读取数组内每个对象的「字符串 / 标量」字段。
 * 不做完整 JSON 解析：嵌套对象/数组会被跳过，够用且不会误解码。
 * 方法：
 *   objectsInArray：取 "key": [ {...}, {...} ] 中每个对象的字段表
 *   getString：取顶层对象里的一个字符串字段（如 {"data":"https://..."} 的 data）
 */
public final class JsonLite {

    private JsonLite() {
    }

    /** 取顶层数组里每个对象的平铺字段（值为字符串）。 */
    public static List<Map<String, String>> objectsInArray(String json, String arrayKey) {
        List<Map<String, String>> result = new ArrayList<>();
        if (json == null || arrayKey == null) {
            return result;
        }
        int keyIdx = json.indexOf("\"" + arrayKey + "\"");
        if (keyIdx < 0) {
            return result;
        }
        int arrStart = json.indexOf('[', keyIdx);
        if (arrStart < 0) {
            return result;
        }
        int arrEnd = matchEnd(json, arrStart, '[', ']');
        if (arrEnd < 0) {
            arrEnd = json.length();
        }
        String arr = json.substring(arrStart + 1, arrEnd);

        int i = 0;
        int n = arr.length();
        while (i < n) {
            int objStart = arr.indexOf('{', i);
            if (objStart < 0) {
                break;
            }
            int objEnd = matchEnd(arr, objStart, '{', '}');
            if (objEnd < 0) {
                break;
            }
            result.add(parseFlatObject(arr.substring(objStart + 1, objEnd)));
            i = objEnd + 1;
        }
        return result;
    }

    /**
     * 取顶层或指定键对应的嵌套对象平铺字段，找不到返回空 Map。
     * objectKey 为空时取顶层对象；典型场景：{"code":1,"info":{"vod_play_from":"...","vod_play_url":"..."}}。
     */
    public static Map<String, String> objectFields(String json, String objectKey) {
        if (json == null) {
            return Map.of();
        }
        int searchFrom = 0;
        if (objectKey != null && !objectKey.isBlank()) {
            int keyIdx = json.indexOf("\"" + objectKey.trim() + "\"");
            if (keyIdx < 0) {
                return Map.of();
            }
            searchFrom = keyIdx + objectKey.trim().length() + 2;
        }
        int start = json.indexOf('{', searchFrom);
        if (start < 0) {
            return Map.of();
        }
        int end = matchEnd(json, start, '{', '}');
        String obj = end < 0 ? json.substring(start + 1) : json.substring(start + 1, end);
        return parseFlatObject(obj);
    }

    /**
     * 取顶层对象里的一个字符串字段，取不到返回 null。
     * 典型场景：接口回 {"data":"https://中间页"}，需要把 data 拿出来再跳一次。
     * 若该字段本身是嵌套对象/数组，会被当作「无此字段」返回 null。
     */
    public static String getString(String json, String field) {
        if (json == null || field == null) {
            return null;
        }
        return objectFields(json, null).get(field);
    }

    /** 读取对象的平铺字段：嵌套对象/数组跳过，字符串做反转义。 */
    private static Map<String, String> parseFlatObject(String obj) {
        Map<String, String> map = new LinkedHashMap<>();
        int i = 0;
        int n = obj.length();
        while (i < n) {
            int quote = obj.indexOf('"', i);
            if (quote < 0) {
                break;
            }
            StringBuilder key = new StringBuilder();
            i = quote + 1;
            while (i < n) {
                char c = obj.charAt(i);
                if (c == '\\' && i + 1 < n) {
                    i += 2;
                    continue;
                }
                if (c == '"') {
                    i++;
                    break;
                }
                key.append(c);
                i++;
            }
            while (i < n && Character.isWhitespace(obj.charAt(i))) {
                i++;
            }
            if (i >= n || obj.charAt(i) != ':') {
                continue;
            }
            i++;
            while (i < n && Character.isWhitespace(obj.charAt(i))) {
                i++;
            }
            if (i >= n) {
                break;
            }
            char c = obj.charAt(i);
            if (c == '"') {
                StringBuilder val = new StringBuilder();
                i++;
                while (i < n) {
                    char ch = obj.charAt(i);
                    if (ch == '\\' && i + 1 < n) {
                        i = unescape(obj, i, val);
                        continue;
                    }
                    if (ch == '"') {
                        i++;
                        break;
                    }
                    val.append(ch);
                    i++;
                }
                map.put(key.toString(), val.toString());
            } else if (c == '{' || c == '[') {
                int end = matchEnd(obj, i, c, c == '{' ? '}' : ']');
                i = end < 0 ? n : end + 1;
            } else {
                int start = i;
                while (i < n && ",}]".indexOf(obj.charAt(i)) < 0) {
                    i++;
                }
                map.putIfAbsent(key.toString(), obj.substring(start, i).trim());
            }
        }
        return map;
    }

    /** 处理一个反斜杠转义，返回新的下标。 */
    private static int unescape(String s, int slash, StringBuilder out) {
        char next = s.charAt(slash + 1);
        switch (next) {
            case 'n' -> out.append('\n');
            case 'r' -> out.append('\r');
            case 't' -> out.append('\t');
            case 'b' -> out.append('\b');
            case 'f' -> out.append('\f');
            case 'u' -> {
                if (slash + 5 < s.length()) {
                    try {
                        out.append((char) Integer.parseInt(s.substring(slash + 2, slash + 6), 16));
                        return slash + 6;
                    } catch (NumberFormatException ignored) {
                        out.append('u');
                    }
                } else {
                    out.append('u');
                }
            }
            default -> out.append(next);
        }
        return slash + 2;
    }

    /** 从 openIdx 处的开括号开始，找到配对的闭括号下标。 */
    private static int matchEnd(String s, int openIdx, char open, char close) {
        int depth = 0;
        boolean inString = false;
        for (int i = openIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == open) {
                depth++;
            } else if (c == close) {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }
}
