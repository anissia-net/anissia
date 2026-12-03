import {codeAttach, codeWing, wings} from "nabi-note";
import type {Wing} from "nabi-note";

const WINGS: readonly Wing[] = wings()
  .allBasic()
  .use('diff')
  .drop('code')
  .use({...codeWing, attach: codeAttach})
  .build();

export function noteWings(): readonly Wing[] {
  return WINGS;
}

const EMBED_SELECTOR = 'img,video,audio,iframe,embed,object,svg,canvas,hr';

export function isBlankNote(html: string): boolean {
  const body = new DOMParser().parseFromString(html ?? '', 'text/html').body;
  return !body.querySelector(EMBED_SELECTOR) && !(body.textContent ?? '').replace(/​/g, '').trim();
}
