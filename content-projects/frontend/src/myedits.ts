/*
 * "My edits" in the console: the user's own changes, by day, with their values before and after. Fields of any number of
 * them can be copied, or added to a project.
 */
import { headerHtml } from "@shared/console";
import { keep } from "./buffer";
import { chooseProject } from "./chooseproject";
import { bindDiff, button, chosen, date, esc, failed, fieldValuesHtml, notify, plural, projects } from "./common";
import { actionText, editCopy, edits } from "./history";
import type { Copy, Edit, Project } from "./model";

export function drawMyEdits(main: HTMLElement, added: (project: Project) => void): void {
    let shown: Edit[] = [];
    let more = false;
    let latest = 0;
    main.innerHTML = headerHtml("My edits", "What you changed on this AEM in the last 30 days. Only you can see this list.",
        button("Copy", "data-do='copy' disabled") + button("Add to project…", "data-do='project' disabled", "cta")) +
        "<div class='twu-Projects-tools'><span class='twu-Projects-picked' role='status'></span>" +
        "<input type='search' class='twu-Projects-input' name='q' placeholder='Search properties, components and pages' aria-label='Search your edits'></div>" +
        "<div class='twu-Projects-body'></div>";
    const body = main.querySelector<HTMLElement>(".twu-Projects-body")!;
    const search = main.querySelector<HTMLInputElement>("[name=q]")!;
    const action = (name: string) => main.querySelector<HTMLButtonElement>(".twu-Console-actions [data-do=" + name + "]")!;
    /** As copied values; the oldest first, so that of a field that was changed twice the last value stays. */
    const picked = (): Copy[] => chosen(body, shown).map((e) => editCopy(e, e.names)).reverse();

    const draw = () => {
        // what was chosen stays chosen when more is shown
        const on = new Set(Array.from(body.querySelectorAll<HTMLInputElement>("[data-field]:checked")).map((b) => b.dataset.key));
        const open = new Set(Array.from(body.querySelectorAll<HTMLElement>("details[open]")).map((d) => d.dataset.key));
        let day = "";
        body.innerHTML = shown.length ? shown.map((e, i) => {
            const on = new Date(e.at).toLocaleDateString(undefined, { weekday: "long", day: "numeric", month: "long" });
            const head = on === day ? "" : "<h3 class='twu-Projects-day'>" + esc(on) + "</h3>";
            day = on;
            return head + editHtml(e, i);
        }).join("") + (more ? "<p class='twu-Projects-more'>" + button("Show older edits", "data-do='more'") + "</p>" : "")
            : "<p class='twu-Projects-none'>" + (search.value.trim() ? "Nothing matches the search." : "You changed nothing in the last 30 days. What you save in dialogs, and what you deploy from content projects, is listed here.") + "</p>";
        body.querySelectorAll<HTMLInputElement>("[data-field]").forEach((b) => (b.checked = on.has(b.dataset.key)));
        body.querySelectorAll<HTMLDetailsElement>("details").forEach((d) => (d.open = open.has(d.dataset.key) || !!search.value.trim()));
        bindDiff(body, (n) => {
            main.querySelector(".twu-Projects-picked")!.textContent = n ? plural(n, "field") + " selected" : "Select edits to copy them";
            action("project").disabled = !n;
            // the clipboard holds the values of one component
            action("copy").disabled = body.querySelectorAll(".twu-Projects-diff [data-all]:checked").length !== 1;
            action("copy").title = n && action("copy").disabled ? "Copying takes the edits of one component at a time. Add them to a project instead." : "";
        });
        body.querySelector("[data-do=more]")?.addEventListener("click", () => load(true).catch(failed));
    };

    const load = async (older: boolean) => {
        const mine = ++latest;
        const found = await edits(search.value, older ? shown[shown.length - 1].id : "");
        if (mine === latest && body.isConnected) {
            shown = older ? shown.concat(found.edits) : found.edits;
            more = found.more;
            draw();
        }
    };

    let typing = 0;
    search.addEventListener("input", () => {
        clearTimeout(typing);
        typing = window.setTimeout(() => load(false).catch(failed), 200);
    });
    action("copy").addEventListener("click", async () => {
        const copy = picked()[0];
        notify(plural(copy.fields.length, "field") + " copied. " + (await keep(copy) ? "Paste them in the Content projects panel of the page editor, here or on another site."
            : "Paste them in the Content projects panel of the page editor. (The browser did not allow the clipboard, which other sites need.)"));
    });
    action("project").addEventListener("click", async () => {
        try {
            const copies = picked();
            chooseProject(copies, await projects(), (project) => {
                notify(plural(copies.reduce((n, c) => n + c.fields.length, 0), "field") + " added to \"" + project.title + "\"");
                added(project);
            });
        } catch (err) {
            failed(err);
        }
    });
    body.innerHTML = "<p class='twu-Projects-none'>Loading…</p>";
    load(false).catch((err) => (body.innerHTML = "<p class='twu-Projects-none'>" + esc((err as Error).message) + "</p>"));
}

function editHtml(e: Edit, i: number): string {
    const from = e.from && e.from !== window.location.origin ? " · values from " + e.from.replace(/^https?:\/\//, "") : "";
    return "<section class='twu-Projects-diff twu-Projects-edit' data-item='" + i + "'><header class='twu-Projects-diffHead'>" +
        "<input type='checkbox' data-all aria-label='Select " + esc(e.title) + "'><div class='twu-Projects-diffTitle'><strong>" + esc(e.title) + "</strong><span class='twu-Projects-muted'>" + esc(e.pageTitle || e.page) + "</span>" +
        "<span class='twu-Projects-kind is-" + ({ added: "added", removed: "removed", edited: "changed" }[e.action as string] || "same") + "'>" + esc(actionText(e)) + "</span>" +
        "<span class='twu-Projects-muted twu-Projects-when'>" + esc(date(e.at)) + esc(from) + "</span></div></header>" +
        "<details data-key='" + esc(e.id) + "'><summary>" + esc(e.fields.map((f) => f.label).join(", ")) + "</summary>" +
        "<p><a href='/editor.html" + esc(encodeURI(e.page)) + ".html' target='_blank'>" + esc(e.page) + "</a><br><code class='twu-Projects-path'>" + esc(e.path) + "</code></p>" +
        "<table class='twu-Projects-table'><thead><tr><th></th><th>Property</th><th>Before</th><th>After</th></tr></thead><tbody>" + e.fields.map((f) =>
            "<tr><td><input type='checkbox' data-field='" + esc(f.name) + "' data-key='" + esc(e.id + " " + f.name) + "' aria-label='Select " + esc(f.label) + "'></td><td><strong>" + esc(f.label) + "</strong>" +
            (f.label === f.name ? "" : "<code class='twu-Projects-path'>" + esc(f.name) + "</code>") + "</td><td class='is-before'>" + fieldValuesHtml({ ...f, values: f.before }, true) +
            "</td><td class='is-after'>" + fieldValuesHtml(f, true) + "</td></tr>").join("") + "</tbody></table></details></section>";
}
