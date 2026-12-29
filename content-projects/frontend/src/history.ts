/*
 * The user's own edits of the last 30 days (EditHistory.java), to look at and to copy as values of a project.
 */
import { request } from "./common";
import type { Copy, Edit } from "./model";

const URL_HISTORY = "/bin/twu-content-projects/history.json";

export interface History {
    days: number;
    edits: Edit[];
    more: boolean;
}

export function edits(query = "", before = ""): Promise<History> {
    const params = new URLSearchParams();
    if (query.trim()) {
        params.set("q", query.trim());
    }
    if (before) {
        params.set("before", before);
    }
    return request<History>(URL_HISTORY, params.toString());
}

export function actionText(edit: Edit): string {
    const project = edit.projectTitle ? "\"" + edit.projectTitle + "\"" : "a project";
    return { edited: "Edited", added: "Added", removed: "Deleted", applied: "Applied copied values", deployed: "Deployed from " + project,
        rolledBack: "Rolled back " + project }[edit.action] || edit.action;
}

/** The edit as copied values: what was saved, or what a deleted component had. `names`: only these fields. */
export function editCopy(edit: Edit, names?: string[]): Copy {
    return {
        type: edit.type, title: edit.title, path: edit.path, pageTitle: edit.pageTitle, origin: window.location.origin,
        fields: edit.fields.filter((f) => !names || names.indexOf(f.name) >= 0)
            .map((f) => ({ name: f.name, label: f.label, values: edit.action === "removed" ? f.before : f.values }))
    };
}
