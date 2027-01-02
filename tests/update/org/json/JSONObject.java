package org.json;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Android に入っている org.json のうち、Release が使う分だけの代用品。 */
public class JSONObject {
    /** JSON の null。optString は、本物と同じく "null" を返す。 */
    static final Object NULL = new Object() {
        @Override public String toString() { return "null"; }
    };
    private final Map<String, Object> map;

    private JSONObject(Map<String, Object> map) { this.map = map; }

    public JSONObject(String json) throws JSONException {
        Reader r = new Reader(json);
        Object all = r.value();
        if (!(all instanceof JSONObject)) throw new JSONException("not an object");
        map = ((JSONObject) all).map;
    }

    private Object get(String name) throws JSONException {
        Object v = map.get(name);
        if (v == null) throw new JSONException("no value for " + name);
        return v;
    }

    public String getString(String name) throws JSONException { return get(name).toString(); }

    public String optString(String name) {
        Object v = map.get(name);
        return v == null ? "" : v.toString();
    }

    public long getLong(String name) throws JSONException {
        try {
            return (long) Double.parseDouble(get(name).toString());
        } catch (NumberFormatException e) {
            throw new JSONException("not a number: " + name);
        }
    }

    public JSONArray getJSONArray(String name) throws JSONException {
        Object v = get(name);
        if (v instanceof JSONArray) return (JSONArray) v;
        throw new JSONException("not an array: " + name);
    }

    private static final class Reader {
        final String s;
        int at;

        Reader(String s) { this.s = s; }

        char next() throws JSONException {
            while (at < s.length() && Character.isWhitespace(s.charAt(at))) at++;
            if (at >= s.length()) throw new JSONException("end of input");
            return s.charAt(at);
        }

        boolean skip(char c) throws JSONException {
            if (next() != c) return false;
            at++;
            return true;
        }

        void need(char c) throws JSONException {
            if (!skip(c)) throw new JSONException("expected " + c + " at " + at);
        }

        Object value() throws JSONException {
            if (skip('{')) {
                Map<String, Object> m = new HashMap<>();
                if (skip('}')) return new JSONObject(m);
                do {
                    next();
                    String name = string();
                    need(':');
                    m.put(name, value());
                } while (skip(','));
                need('}');
                return new JSONObject(m);
            }
            if (skip('[')) {
                List<Object> l = new ArrayList<>();
                if (skip(']')) return new JSONArray(l);
                do l.add(value()); while (skip(','));
                need(']');
                return new JSONArray(l);
            }
            if (next() == '"') return string();
            int from = at;
            while (at < s.length() && "{}[],:\" \n\r\t".indexOf(s.charAt(at)) < 0) at++;
            String word = s.substring(from, at);
            if (word.equals("null")) return NULL;
            if (word.matches("true|false|-?[0-9.eE+-]+")) return word;
            throw new JSONException("unknown value " + word);
        }

        String string() throws JSONException {
            need('"');
            StringBuilder b = new StringBuilder();
            while (at < s.length()) {
                char c = s.charAt(at++);
                if (c == '"') return b.toString();
                if (c == '\\' && at < s.length()) {
                    c = s.charAt(at++);
                    int i = "nrtbf".indexOf(c);
                    if (i >= 0) c = "\n\r\t\b\f".charAt(i);
                    if (c == 'u') {
                        c = (char) Integer.parseInt(s.substring(at, at + 4), 16);
                        at += 4;
                    }
                }
                b.append(c);
            }
            throw new JSONException("unterminated string");
        }
    }
}
