// Test stand-in for the replay check, not the real class.
package org.json;
final class JsonReader {
    private final String s; private int i;
    JsonReader(String s) { this.s = s; }
    private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
    Object value() {
        ws(); char c = s.charAt(i);
        if (c == '{') {
            i++; JSONObject o = new JSONObject(); ws();
            if (s.charAt(i) == '}') { i++; return o; }
            while (true) { ws(); String k = str(); ws(); i++; o.m.put(k, value()); ws(); if (s.charAt(i++) == '}') return o; }
        }
        if (c == '[') {
            i++; JSONArray a = new JSONArray(); ws();
            if (s.charAt(i) == ']') { i++; return a; }
            while (true) { a.v.add(value()); ws(); if (s.charAt(i++) == ']') return a; }
        }
        if (c == '"') return str();
        int j = i; while (j < s.length() && ",]} \n\r\t".indexOf(s.charAt(j)) < 0) j++;
        String t = s.substring(i, j); i = j;
        if (t.equals("true")) return true; if (t.equals("false")) return false; if (t.equals("null")) return null;
        if (t.matches("-?\\d+")) return Long.parseLong(t);
        return Double.parseDouble(t);
    }
    private String str() {
        StringBuilder b = new StringBuilder(); i++;
        while (true) {
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c == '\\') { char d = s.charAt(i++);
                switch (d) { case 'n': b.append('\n'); break; case 't': b.append('\t'); break; case 'r': b.append('\r'); break; case 'b': b.append('\b'); break; case 'f': b.append('\f'); break;
                    case 'u': b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; break; default: b.append(d); } }
            else b.append(c);
        }
    }
}
