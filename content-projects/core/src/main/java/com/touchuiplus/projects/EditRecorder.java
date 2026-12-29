package com.touchuiplus.projects;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletResponse;

import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ResourceResolver;
import org.apache.sling.servlets.post.Modification;
import org.apache.sling.servlets.post.ModificationType;
import org.apache.sling.servlets.post.SlingPostProcessor;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.touchuiplus.shared.JsonReader;

/**
 * Keeps what the page editor saves in the {@link EditHistory} of the user: dialogs, page properties, editing in place, and
 * adding or deleting a component. All of it goes through the Sling POST servlet, which calls {@link #process} with the
 * changes before it saves them; the filter keeps them when that went well.
 *
 * The editor's script sends the dialog's fields along (":twu-fields", which the POST servlet ignores), for their labels and
 * the properties that belong together: {fields: [{name, label, names}], secret: [names of password fields]}. Without it
 * every property is a field with its name as the label.
 */
@Component(service = { SlingPostProcessor.class, Filter.class }, property = {
    "sling.filter.scope=REQUEST", "sling.filter.methods=POST", "sling.filter.pattern=/(content|conf)/.*", "service.ranking:Integer=-1000" })
public class EditRecorder implements SlingPostProcessor, Filter {

    static final String FIELDS = ":twu-fields";
    private static final String EDITS = EditRecorder.class.getName();
    private static final Logger LOG = LoggerFactory.getLogger(EditRecorder.class);

    @Reference
    private EditHistory history;

    // ------------------------------------------------------------------ keeping what was saved

    @Override
    @SuppressWarnings("unchecked")
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        chain.doFilter(request, response);
        List<Edit> edits = (List<Edit>) request.getAttribute(EDITS);
        if (edits != null && ((HttpServletResponse) response).getStatus() < 400) {
            history.add(((SlingHttpServletRequest) request).getResourceResolver().getUserID(), edits);
        }
    }

    @Override
    public void init(FilterConfig config) {
        // nothing to prepare
    }

    @Override
    public void destroy() {
        // nothing to release
    }

    // ------------------------------------------------------------------ comparing

    @Override
    public void process(SlingHttpServletRequest request, List<Modification> changes) {
        ResourceResolver now = request.getResourceResolver();
        Map<String, Set<String>> components = new LinkedHashMap<>();
        // another session: what is saved until now
        try (ResourceResolver before = now.clone(null)) {
            for (Modification change : changes) {
                String path = change.getType() == ModificationType.COPY ? change.getDestination() : change.getSource();
                if (change.getType() != ModificationType.MOVE && change.getType() != ModificationType.ORDER && isContent(path)) {
                    String component = component(request, before, now, path);
                    if (component != null) {
                        components.computeIfAbsent(component, k -> new LinkedHashSet<>()).add(path.equals(component) ? "" : path.substring(component.length() + 1));
                    }
                }
            }
            List<Edit> edits = new ArrayList<>();
            for (Map.Entry<String, Set<String>> c : components.entrySet()) {
                boolean mine = c.getKey().equals(target(request));
                edits.add(edit(before, now, c.getKey(), c.getValue(), mine ? request.getParameter(FIELDS) : null));
            }
            if (!edits.isEmpty()) {
                request.setAttribute(EDITS, edits);
            }
        } catch (Exception ex) {
            // the edit itself has to be saved
            LOG.warn("An edit of {} is not kept: {}", now.getUserID(), ex.getMessage(), ex);
        }
    }

    private static boolean isContent(String path) {
        try {
            return path != null && (path.endsWith("/jcr:content") ? path.startsWith("/content/") : Targets.checkPath(path) != null);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    /** What the form was sent to: "container/" and "container/*" add something to the container. */
    private static String target(SlingHttpServletRequest request) {
        return request.getResource().getPath().replaceAll("/\\*?$", "");
    }

    /** The component a change belongs to: the one the form is for, or else the nearest one around it. */
    private static String component(SlingHttpServletRequest request, ResourceResolver before, ResourceResolver now, String path) {
        String target = target(request);
        if (path.startsWith(target + "/") && isComponent(now.getResource(target))) {
            String child = path.substring(target.length() + 1).replaceAll("/.*", "");
            for (String name : request.getParameterMap().keySet()) {
                String sent = name.replaceFirst("^\\./", "");
                // a component can keep the type of an image or list in a child node: it is still a part of this one.
                // Not so a component that is added, although it can have the name of a property sent with it
                if (sent.startsWith(child + "/") || sent.startsWith(child + "@") && before.getResource(target + "/" + child) != null) {
                    return target;
                }
            }
        }
        for (String p = path; p.contains("/jcr:content"); p = p.substring(0, p.lastIndexOf('/'))) {
            if (isComponent(now.getResource(p)) || isComponent(before.getResource(p))) {
                return p;
            }
        }
        return null;
    }

    private static boolean isComponent(Resource r) {
        return r != null && r.getValueMap().containsKey("sling:resourceType");
    }

    private static Edit edit(ResourceResolver before, ResourceResolver now, String path, Set<String> changed, String sent) {
        Resource old = before.getResource(path);
        Resource made = now.getResource(path);
        String type = (made == null ? old : made).getValueMap().get("sling:resourceType", "");
        Edit edit = new Edit(now, old == null ? Edit.ADDED : made == null ? Edit.REMOVED : Edit.EDITED, path, type);
        if (old == null || made == null) {
            edit.whole(old == null ? null : Values.tree(old), made == null ? null : Values.tree(made));
            return edit;
        }
        Map<String, Object> json = Values.map(sent == null ? null : JsonReader.parse(sent));
        List<String> done = strings(json.get("secret"));
        for (Object f : json.get("fields") instanceof List ? (List<?>) json.get("fields") : new ArrayList<>()) {
            Map<String, Object> field = Values.map(f);
            List<String> names = strings(field.get("names"));
            names.removeIf(n -> !isName(n));
            if (!names.isEmpty() && names.stream().noneMatch(n -> isIn(n, done) || done.stream().anyMatch(d -> d.startsWith(n + "/")))) {
                compare(edit, old, made, String.valueOf(field.get("name")), String.valueOf(field.get("label")), names);
            }
            done.addAll(names);
        }
        Set<String> rest = new LinkedHashSet<>();
        for (String name : changed) {
            // an item of a multifield is part of that
            String field = name.replaceFirst("/item\\d+(?:/.*)?$", "").replaceFirst("(/item\\d+)/.*", "");
            if (isName(field) && !isIn(field, done)) {
                rest.add(field);
            }
        }
        for (String name : rest) {
            // a node that was made for the properties in it
            if (rest.stream().noneMatch(n -> n.startsWith(name + "/")) && done.stream().noneMatch(n -> n.startsWith(name + "/"))) {
                compare(edit, old, made, name, null, Arrays.asList(name));
            }
        }
        return edit;
    }

    private static void compare(Edit edit, Resource old, Resource made, String name, String label, List<String> names) {
        Map<String, Map<String, Object>> before = new LinkedHashMap<>();
        Map<String, Map<String, Object>> after = new LinkedHashMap<>();
        for (String n : names) {
            before.put(n, Values.read(old, n));
            after.put(n, Values.read(made, n));
        }
        edit.field(names.contains(name) ? name : names.get(0), label, before, after);
    }

    private static boolean isIn(String name, List<String> fields) {
        return fields.stream().anyMatch(f -> name.equals(f) || name.startsWith(f + "/"));
    }

    private static boolean isName(String name) {
        try {
            // what AEM notes itself with every change
            return !name.isEmpty() && !name.matches("(?:.*/)?cq:last[A-Z].*") && name.equals(Values.checkName(name));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static List<String> strings(Object list) {
        List<String> out = new ArrayList<>();
        if (list instanceof List) {
            ((List<?>) list).forEach(v -> out.add(String.valueOf(v)));
        }
        return out;
    }
}
