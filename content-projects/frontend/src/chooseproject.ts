import { esc, field as formField, inputValue, modal, plural, post, projectFields } from "./common";
import type { Copy, Field, Project } from "./model";

let lastProject = "";

/** Ask for a project, or a new one, and add components' values to it. */
export function chooseProject(copies: Copy[], all: { id: string; title: string }[], done: (project: Project) => void): void {
    const fields = ([] as Field[]).concat(...copies.map((copy) => copy.fields));
    const first = all.some((p) => p.id === lastProject) ? lastProject : all[0]?.id;
    const el = modal("Add to a content project", "<p>" + esc(plural(fields.length, "field")) + " of " + esc(copies.length === 1 ? copies[0].title : plural(copies.length, "edit")) + ": " +
        esc(Array.from(new Set(fields.map((f) => f.label))).join(", ")) + "</p>" +
        formField("Project", "<select name='project' class='twu-Projects-input'>" + all.map((p) =>
            "<option value='" + esc(p.id) + "'" + (p.id === first ? " selected" : "") + ">" + esc(p.title) + "</option>").join("") +
            "<option value=''>New project…</option></select>") +
        "<div class='twu-Projects-new'>" + projectFields() + "</div>", [{ text: "Cancel" }, {
        text: "Add", variant: "cta", run: async (root) => {
            const id = root.querySelector<HTMLSelectElement>("[name=project]")!.value;
            const entry = JSON.stringify(copies);
            const project = await post<Project>(id ? { action: "add", project: id, entry }
                : { action: "create", title: inputValue(root, "title"), description: inputValue(root, "description"), entry });
            lastProject = project.id;
            done(project);
        }
    }]);
    const select = el.querySelector<HTMLSelectElement>("[name=project]")!;
    const show = () => (el.querySelector<HTMLElement>(".twu-Projects-new")!.hidden = !!select.value);
    select.addEventListener("change", () => {
        show();
        if (!select.value) {
            el.querySelector<HTMLElement>("[name=title]")!.focus();
        }
    });
    show();
    (all.length ? select : el.querySelector<HTMLElement>("[name=title]")!).focus();
}
