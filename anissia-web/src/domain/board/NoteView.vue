<template>
  <div class="as-note-view">
    <Teleport v-if="floatingOutline" to="body">
      <div ref="outlineTools" class="as-note-outline-tools as-note-outline-floating" hidden></div>
    </Teleport>
    <div ref="root" class="nabi-content" v-html="html"></div>
  </div>
</template>

<script setup lang="ts">
import "nabi-note/nabi.css";
import "../../common/nabi.pcss";
import {computed, onBeforeUnmount, onMounted, ref, watch} from "vue";
import {attachViewer} from "nabi-note/viewer";
import type {ViewerAttachment} from "nabi-note/viewer";
import {sanitizeNote} from "../../common/sanitize";
import {mountNoteOutline} from "../../common/noteOutline";

const props = defineProps({
  content: String,
  floatingOutline: Boolean
});

const root = ref<HTMLElement>();
const outlineTools = ref<HTMLElement>();

const html = computed(() => sanitizeNote(props.content ?? ''));

let viewer: ViewerAttachment | null = null;
let outline: ReturnType<typeof mountNoteOutline> | null = null;

function attach() {
  outline?.unmount();
  viewer?.unmount();
  viewer = root.value ? attachViewer(root.value, {locale: 'ko'}) : null;
  outline = root.value && outlineTools.value ? mountNoteOutline(root.value, outlineTools.value) : null;
}

onMounted(attach);

watch(html, attach, {flush: 'post'});

onBeforeUnmount(() => {
  outline?.unmount();
  outline = null;
  viewer?.unmount();
  viewer = null;
});
</script>
