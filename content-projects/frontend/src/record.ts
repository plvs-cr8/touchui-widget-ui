/*
 * Tell the server which fields a dialog has when it is saved, for the user's edit history (EditRecorder.java): their
 * labels, the properties that belong together, and which are passwords, that are never kept. The Sling POST servlet ignores
 * names that start with a colon.
 */
import { dialogFields, readField, split } from "./form";

const NAME = ":twu-fields";

export function fieldNames(form: HTMLElement): { fields: { name: string; label: string; names: string[] }[]; secret: string[] } {
    return {
        fields: dialogFields(form).map((f) => {
            const { name, label, values } = readField(form, f);
            return { name, label, names: Object.keys(values) };
        }).filter((f) => f.names.length),
        secret: Array.from(form.querySelectorAll("input[type=password][name]")).map((c) => split(c).path).filter(Boolean)
    };
}

export function recordFields(form: HTMLFormElement): void {
    const input = document.createElement("input");
    input.type = "hidden";
    input.name = NAME;
    form.appendChild(input);
    const fill = () => {
        try {
            input.value = JSON.stringify(fieldNames(form));
        } catch {
            input.value = "";
        }
    };
    fill();
    // before the editor collects the form
    form.addEventListener("submit", fill, true);
    form.addEventListener("click", (e) => {
        if ((e.target as Element).closest?.(".cq-dialog-submit")) {
            fill();
        }
    }, true);
}
