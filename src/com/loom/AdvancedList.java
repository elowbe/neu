package com.loom;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.List;
import java.util.ArrayList;
import java.util.Arrays;
import java.lang.reflect.Method;

public class AdvancedList {
    private List<Object> internalList;

    public AdvancedList(List<Object> list) {
        this.internalList = new ArrayList<>(list);
    }

    public AdvancedList(Object[] array) {
        this.internalList = new ArrayList<>(Arrays.asList(array));
    }

    public AdvancedList(JSONArray jsonArray) {
        this.internalList = new ArrayList<>();
        for (int i = 0; i < jsonArray.length(); i++) {
            this.internalList.add(jsonArray.get(i));
        }
    }

    public List<Object> toList() {
        return new ArrayList<>(internalList);
    }

    public Object[] toArray() {
        return internalList.toArray();
    }

    public JSONArray toJSONArray() {
        JSONArray array = new JSONArray();
        for (Object obj : internalList) {
            if (obj != null) {
                try {
                    Method toJSONMethod = null;
                    for (Method method : obj.getClass().getMethods()) {
                        if (method.getName().equalsIgnoreCase("toJSON") && 
                            method.getParameterCount() == 0) {
                            toJSONMethod = method;
                            break;
                        }
                    }
                    if (toJSONMethod != null) {
                        array.put(toJSONMethod.invoke(obj));
                    } else {
                        array.put(obj);
                    }
                } catch (Exception e) {
                    array.put(obj);
                }
            } else {
                array.put(JSONObject.NULL);
            }
        }
        return array;
    }

    public void add(Object element) {
        internalList.add(element);
    }

    public void remove(Object element) {
        internalList.remove(element);
    }

    public Object get(int index) {
        return internalList.get(index);
    }

    public int size() {
        return internalList.size();
    }

    public boolean isEmpty() {
        return internalList.isEmpty();
    }

    public void clear() {
        internalList.clear();
    }

    @Override
    public String toString() {
        return internalList.toString();
    }
}