package org.json;
import java.util.List;
public class JSONArray {
    final List<Object> list;
    JSONArray(List<Object> list) { this.list = list; }
    public int length() { return list.size(); }
    public JSONObject getJSONObject(int i) throws JSONException {
        if (i < list.size() && list.get(i) instanceof JSONObject) return (JSONObject) list.get(i);
        throw new JSONException("no object at " + i);
    }
}
