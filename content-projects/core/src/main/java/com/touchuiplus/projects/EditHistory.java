package com.touchuiplus.projects;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.apache.sling.api.resource.LoginException;
import org.apache.sling.api.resource.PersistenceException;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ResourceResolver;
import org.apache.sling.api.resource.ResourceResolverFactory;
import org.apache.sling.api.resource.ResourceUtil;
import org.apache.sling.api.resource.ValueMap;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.touchuiplus.shared.JsonReader;

/**
 * What every user changed in the last 30 days:
 *
 * <pre>
 * /var/touch-ui-plus/edit-history         made by repoinit; only the service user (and administrators) can read it
 *     5f1c...                             a user: a hash of the id, and userId
 *         2026-12-23                      a day (UTC)
 *             e1798000000000-3fa9c1       an edit: its time, and at, action, path, type, title, ..., fields (JSON)
 * </pre>
 *
 * Users get to their own history through this service, which is always asked for the user of the request. Nothing here may
 * keep an edit from being saved: problems are logged.
 */
@Component(service = { EditHistory.class, Runnable.class }, property = {
    // more than once a day, for servers that do not run all night
    "scheduler.expression=0 15 * * * ?", "scheduler.concurrent:Boolean=false", "scheduler.runOn=LEADER" })
public class EditHistory implements Runnable {

    public static final int DAYS = 30;

    static final String ROOT = "/var/touch-ui-plus/edit-history";
    private static final String SERVICE = "edit-history";
    private static final String ID = "e\\d{13}-[0-9a-f]{6}";
    private static final Logger LOG = LoggerFactory.getLogger(EditHistory.class);

    @Reference
    private ResourceResolverFactory resolvers;

    /** Tests set another one. */
    Supplier<Instant> clock = Instant::now;

    private ResourceResolver login() throws LoginException {
        return resolvers.getServiceResourceResolver(Collections.singletonMap(ResourceResolverFactory.SUBSERVICE, (Object) SERVICE));
    }

    // ------------------------------------------------------------------ keeping

    /** Keep edits that were saved. */
    public void add(String user, List<Edit> edits) {
        edits.removeIf(e -> e.fields.isEmpty());
        if (edits.isEmpty() || user == null || "anonymous".equals(user)) {
            return;
        }
        try (ResourceResolver resolver = login()) {
            if (resolver.getResource(ROOT) == null) {
                LOG.warn("The edits of {} are not kept: {} is missing", user, ROOT);
                return;
            }
            Instant now = clock.get();
            Map<String, Object> owner = Values.unstructured();
            owner.put("userId", user);
            String path = home(user);
            // committed one by one: requests of the same user can make them at the same time
            ResourceUtil.getOrCreateResource(resolver, path, owner, null, true);
            Resource day = ResourceUtil.getOrCreateResource(resolver, path + "/" + day(now), Values.unstructured(), null, true);
            Calendar at = Calendar.getInstance();
            at.setTimeInMillis(now.toEpochMilli());
            for (Edit edit : edits) {
                Map<String, Object> props = Values.unstructured();
                props.putAll(edit.toMap());
                props.put("at", at);
                props.put("fields", ProjectStore.json(edit.fields));
                resolver.create(day, "e" + now.toEpochMilli() + "-" + UUID.randomUUID().toString().substring(0, 6), props);
            }
            resolver.commit();
        } catch (LoginException | PersistenceException | RuntimeException ex) {
            LOG.warn("The edits of {} are not kept: {}", user, ex.getMessage(), ex);
        }
    }

    private static String day(Instant at) {
        return LocalDate.from(at.atOffset(ZoneOffset.UTC)).toString();
    }

    /** User ids can have any character, and differ in case only. */
    private static String home(String user) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(user.getBytes(StandardCharsets.UTF_8));
            return ROOT + "/" + String.format("%064x", new BigInteger(1, hash));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // ------------------------------------------------------------------ reading

    /**
     * A user's edits, last first.
     *
     * @param query words that all have to be in the edit, or null
     * @param before the id of the last edit that is known already, or null
     * @return days, edits, more (true when there are older ones)
     */
    public Map<String, Object> list(String user, String query, String before, int limit) throws LoginException {
        List<Object> edits = new ArrayList<>();
        boolean more = false;
        try (ResourceResolver resolver = login()) {
            Resource home = resolver.getResource(home(user));
            long oldest = oldest();
            for (Resource day : home == null ? new ArrayList<Resource>() : sorted(home)) {
                for (Resource r : more ? new ArrayList<Resource>() : sorted(day)) {
                    if (r.getName().matches(ID) && time(r) >= oldest && (before == null || r.getName().compareTo(before) < 0) && matches(r, query)) {
                        if (edits.size() == limit) {
                            more = true;
                            break;
                        }
                        edits.add(read(r));
                    }
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", DAYS);
        out.put("edits", edits);
        out.put("more", more);
        return out;
    }

    private static List<Resource> sorted(Resource parent) {
        List<Resource> out = new ArrayList<>();
        parent.getChildren().forEach(out::add);
        out.sort(Comparator.comparing(Resource::getName).reversed());
        return out;
    }

    private long oldest() {
        return clock.get().minus(Duration.ofDays(DAYS)).toEpochMilli();
    }

    private static long time(Resource edit) {
        return Long.parseLong(edit.getName().substring(1, 14));
    }

    private static Map<String, Object> read(Resource r) {
        ValueMap p = r.getValueMap();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", r.getName());
        for (String name : new String[] { "action", "path", "type", "title", "page", "pageTitle" }) {
            out.put(name, p.get(name, ""));
        }
        for (String name : new String[] { "project", "projectTitle", "from" }) {
            if (p.containsKey(name)) {
                out.put(name, p.get(name, ""));
            }
        }
        out.put("at", p.get("at", Calendar.class));
        out.put("fields", JsonReader.parse(p.get("fields", "[]")));
        return out;
    }

    private static boolean matches(Resource r, String query) {
        if (query == null || query.trim().isEmpty()) {
            return true;
        }
        StringBuilder text = new StringBuilder();
        for (String name : new String[] { "path", "type", "title", "pageTitle", "projectTitle", "fields" }) {
            text.append(r.getValueMap().get(name, "")).append('\n');
        }
        return ProjectStore.hasWords(text.toString(), query);
    }

    // ------------------------------------------------------------------ removing

    /** Remove what is older than 30 days, of every user. */
    @Override
    public void run() {
        try (ResourceResolver resolver = login()) {
            Resource root = resolver.getResource(ROOT);
            long oldest = oldest();
            String last = day(Instant.ofEpochMilli(oldest));
            int removed = 0;
            for (Resource home : root == null ? new ArrayList<Resource>() : sorted(root)) {
                for (Resource day : sorted(home)) {
                    if (day.getName().compareTo(last) <= 0) {
                        for (Resource edit : sorted(day)) {
                            if (!edit.getName().matches(ID) || time(edit) < oldest) {
                                resolver.delete(edit);
                                removed++;
                            }
                        }
                        if (!day.hasChildren()) {
                            resolver.delete(day);
                        }
                    }
                }
                if (!home.hasChildren()) {
                    resolver.delete(home);
                }
                resolver.commit();
            }
            if (removed > 0) {
                LOG.info("Removed {} edits that were older than {} days", removed, DAYS);
            }
        } catch (LoginException ex) {
            // not configured here (publish)
            LOG.debug("No edit history: {}", ex.getMessage());
        } catch (PersistenceException | RuntimeException ex) {
            LOG.warn("Old edits could not be removed, trying again in an hour: {}", ex.getMessage(), ex);
        }
    }
}
