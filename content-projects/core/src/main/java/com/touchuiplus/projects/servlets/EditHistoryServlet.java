package com.touchuiplus.projects.servlets;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import javax.servlet.Servlet;
import javax.servlet.http.HttpServletResponse;

import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.SlingHttpServletResponse;
import org.apache.sling.api.resource.LoginException;
import org.apache.sling.api.servlets.SlingSafeMethodsServlet;
import org.apache.sling.servlets.annotations.SlingServletPaths;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import com.touchuiplus.projects.EditHistory;
import com.touchuiplus.shared.JsonWriter;

/**
 * GET /bin/twu-content-projects/history.json?[q=words][&amp;before=id of the last one]: the edits of the user who asks.
 * There is no way to ask for those of somebody else.
 */
@Component(service = Servlet.class)
@SlingServletPaths(EditHistoryServlet.PATH)
public class EditHistoryServlet extends SlingSafeMethodsServlet {

    private static final long serialVersionUID = 1L;

    static final String PATH = "/bin/twu-content-projects/history";
    private static final int PAGE = 50;

    @Reference
    private transient EditHistory history;

    @Override
    protected void doGet(SlingHttpServletRequest request, SlingHttpServletResponse response) throws IOException {
        String user = request.getResourceResolver().getUserID();
        if (user == null || "anonymous".equals(user)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Sign in to see your edits");
            return;
        }
        try {
            Object body = history.list(user, request.getParameter("q"), request.getParameter("before"), PAGE);
            response.setHeader("Cache-Control", "no-store");
            response.setContentType("application/json");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            new JsonWriter(response.getWriter()).value(body);
        } catch (LoginException ex) {
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "The edit history is not set up on this server");
        }
    }
}
