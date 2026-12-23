// Test stand-in for the replay check, not the real class.
package org.json;
import java.util.ArrayList;
import java.util.List;
public class JSONArray {
    final List<Object> v = new ArrayList<>();
    public JSONArray() {}
    public JSONArray(java.util.Collection<?> c) { v.addAll(c); }
    public JSONArray(String s) { v.addAll(((JSONArray) new JsonReader(s).value()).v); }
    public int length() { return v.size(); }
    public JSONArray put(Object o) { v.add(o); return this; }
    public JSONArray put(int o) { v.add(o); return this; }
    public JSONArray put(double o) { v.add(o); return this; }
    public Object get(int i) { return v.get(i); }
    public JSONObject getJSONObject(int i) { return (JSONObject) v.get(i); }
    public JSONArray getJSONArray(int i) { return (JSONArray) v.get(i); }
    public int getInt(int i) { return ((Number) v.get(i)).intValue(); }
    public double getDouble(int i) { return ((Number) v.get(i)).doubleValue(); }
    public String optString(int i, String d) { return i < v.size() ? String.valueOf(v.get(i)) : d; }
    @Override public String toString() { StringBuilder b = new StringBuilder("["); for (int i = 0; i < v.size(); i++) { if (i > 0) b.append(','); JSONObject.write(b, v.get(i)); } return b.append(']').toString(); }
}
