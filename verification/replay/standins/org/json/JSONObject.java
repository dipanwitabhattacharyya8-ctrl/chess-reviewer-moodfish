// Test stand-in for the replay check, not the real class.
package org.json;
import java.util.LinkedHashMap;
import java.util.Map;
public class JSONObject {
    final Map<String, Object> m = new LinkedHashMap<>();
    public JSONObject() {}
    public JSONObject(String s) { m.putAll(((JSONObject) new JsonReader(s).value()).m); }
    public JSONObject put(String k, Object o) { m.put(k, o); return this; }
    public JSONObject put(String k, int o) { m.put(k, o); return this; }
    public JSONObject put(String k, long o) { m.put(k, o); return this; }
    public JSONObject put(String k, boolean o) { m.put(k, o); return this; }
    public JSONObject put(String k, double o) { m.put(k, o); return this; }
    public boolean has(String k) { return m.containsKey(k); }
    public Object get(String k) { return m.get(k); }
    public java.util.Iterator<String> keys() { return m.keySet().iterator(); }
    public Object opt(String k) { return m.get(k); }
    public int getInt(String k) { return ((Number) m.get(k)).intValue(); }
    public long getLong(String k) { return ((Number) m.get(k)).longValue(); }
    public String getString(String k) { return (String) m.get(k); }
    public JSONArray getJSONArray(String k) { return (JSONArray) m.get(k); }
    public int optInt(String k, int d) { return has(k) ? getInt(k) : d; }
    public long optLong(String k, long d) { return has(k) ? getLong(k) : d; }
    public boolean optBoolean(String k, boolean d) { return has(k) ? (Boolean) m.get(k) : d; }
    public String optString(String k, String d) { return has(k) ? String.valueOf(m.get(k)) : d; }
    public JSONArray optJSONArray(String k) { return (JSONArray) m.get(k); }
    static void write(StringBuilder b, Object o) {
        if (o == null) { b.append("null"); return; }
        if (o instanceof JSONObject || o instanceof JSONArray || o instanceof Boolean) { b.append(o); return; }
        if (o instanceof Number) { b.append(o); return; }
        b.append('"');
        for (char c : o.toString().toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 32) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        b.append('"');
    }
    @Override public String toString() {
        StringBuilder b = new StringBuilder("{"); boolean first = true;
        for (Map.Entry<String, Object> e : m.entrySet()) { if (!first) b.append(','); first = false; write(b, e.getKey()); b.append(':'); write(b, e.getValue()); }
        return b.append('}').toString();
    }
}
