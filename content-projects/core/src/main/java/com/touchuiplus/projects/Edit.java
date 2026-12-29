package com.touchuiplus.projects;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ResourceResolver;

import com.day.cq.wcm.api.Page;

/** Something a user changed in one component: its fields, with their values before and after. See {@link EditHistory}. */
public final class Edit {

    public static final String EDITED = "edited";
    public static final String ADDED = "added";
    public static final String REMOVED = "removed";
    /** From the page editor's panel, with copied values. */
    public static final String APPLIED = "applied";
    public static final String DEPLOYED = "deployed";
    public static final String ROLLED_BACK = "rolledBack";

    /** Values of such properties are never kept, whatever kind of field they are edited with. */
    private static final Pattern SECRET = Pattern.compile("(?i).*(?:passw(?:or)?d|passphrase|secret).*");

    public final String action;
    public final String path;
    public final String type;
    public final String title;
    public final String page;
    public final String pageTitle;
    /** The project it came from, and the server its values were copied on; or null. */
    public String project;
    public String projectTitle;
    public String from;
    /** name, label, values (after, by property) and before, as in {@link ProjectStore.Field}. */
    public final List<Object> fields = new ArrayList<>();

    public Edit(ResourceResolver resolver, String action, String path, String type) {
        this.action = action;
        this.path = path;
        this.type = type;
        this.page = Targets.pageOf(path);
        Resource component = type.isEmpty() ? null : resolver.getResource(type);
        String name = type.substring(type.lastIndexOf('/') + 1);
        this.title = path.endsWith("/jcr:content") ? "Page properties" : component == null ? name : component.getValueMap().get("jcr:title", name);
        Page p = Targets.page(resolver, page);
        this.pageTitle = p == null ? "" : Targets.title(p);
    }

    /** Add a field, unless nothing in it changed. */
    public void field(String name, String label, Map<String, Map<String, Object>> before, Map<String, Map<String, Object>> after) {
        boolean changed = false;
        for (Map.Entry<String, Map<String, Object>> a : after.entrySet()) {
            changed |= !Values.same(before.get(a.getKey()), a.getValue());
            if (isSecret(a.getKey()) || hasSecret(before.get(a.getKey())) || hasSecret(a.getValue())) {
                return;
            }
        }
        if (changed) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("name", name);
            out.put("label", label == null || label.isEmpty() ? name : label);
            out.put("values", after);
            out.put("before", before);
            fields.add(out);
        }
    }

    /** Every property and child node of a component that was added (before null) or removed (after null). */
    public void whole(Map<String, Object> before, Map<String, Object> after) {
        for (String part : new String[] { "props", "nodes" }) {
            Map<String, Object> a = Values.map(before == null ? null : before.get(part));
            Map<String, Object> b = Values.map(after == null ? null : after.get(part));
            Set<String> names = new LinkedHashSet<>(a.keySet());
            names.addAll(b.keySet());
            for (String name : names) {
                field(name, name, one(name, a.get(name)), one(name, b.get(name)));
            }
        }
    }

    private static Map<String, Map<String, Object>> one(String name, Object value) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        out.put(name, value == null ? null : Values.map(value));
        return out;
    }

    private static boolean isSecret(String name) {
        return SECRET.matcher(name).matches();
    }

    private static boolean hasSecret(Map<String, Object> value) {
        if (value == null || !Values.NODE.equals(value.get("type"))) {
            return false;
        }
        return Values.map(value.get("props")).keySet().stream().anyMatch(Edit::isSecret)
                || Values.map(value.get("nodes")).values().stream().anyMatch(n -> hasSecret(Values.map(n)));
    }

    Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("action", action);
        out.put("path", path);
        out.put("type", type);
        out.put("title", title);
        out.put("page", page);
        out.put("pageTitle", pageTitle);
        if (project != null) {
            out.put("project", project);
            out.put("projectTitle", projectTitle);
        }
        if (from != null && !from.isEmpty()) {
            out.put("from", from);
        }
        return out;
    }
}
