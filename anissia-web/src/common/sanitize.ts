import {createNabiWith} from "nabi-note";
import type {Nabi} from "nabi-note";
import {noteWings} from "./note";

let filter: Nabi | null = null;

export function sanitizeNote(dirty: string): string {
  const nabi = filter ??= createNabiWith(noteWings()).nabi;
  return nabi.setHtml(dirty ?? '') ? nabi.getHtml() : '';
}
