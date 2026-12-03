<template>

  <div :data-save-scope="post.isNewTopic ? 'page' : ''">
    <div v-if="post.root" class="as-post as-post-head mb-2">
      <input type="text" v-model="topic" placeholder="주제" class="as-input-bare font-medium">
    </div>

    <div class="as-post as-post-editor">
      <div ref="rootElement" v-save-surface class="nabi">
        <div ref="chromeElement" class="nabi-toolbar">
          <div class="nabi-toolbar-row">
            <span ref="toolsElement"></span>
            <div ref="toolbarElement"></div>
          </div>
          <div ref="contextElement" class="nabi-context" hidden></div>
        </div>
        <div ref="surfaceElement" class="nabi-content" contenteditable="true"></div>
      </div>

      <div class="as-post-editor-actions flex items-center justify-end gap-2">
        <input v-if="!post.isNewPost" type="button" value="취소" @click="doCancel" class="as-input-btn py-2"/>
        <input type="button" value="작성완료" data-save-button :disabled="saving" @click="doSave" class="as-btn-primary py-2"/>
      </div>
    </div>
  </div>

</template>

<script setup lang="ts">
import "nabi-note/nabi.css";
import "../../common/nabi.pcss";
import {resolveNoteLink} from '../../common/noteLink';
import {vSaveSurface} from '../../common/saveShortcut';
import {computed, onBeforeUnmount, onMounted, Ref, ref, watch} from "vue";
import {Post} from "./Post";
import {useRouter} from "vue-router";
import {
  browserHistoryStorage,
  createNabiWith,
  mountContextToolbar,
  mountHints,
  mountLocalHistory,
  mountPickedMark,
  mountSticky,
  mountSurface,
  mountToolbar,
  mountViewTools,
  openHistoryPanel,
  renderStoredHtml,
  watchSettle,
} from "nabi-note";
import type {Nabi} from "nabi-note";
import {mountDiffWing, type DiffWingMount} from "nabi-note/diff";
import {attachViewer} from "nabi-note/viewer";
import {isBlankNote, noteWings} from "../../common/note";
import boardRemote from "./remote/boardRemote";
import toast from "../../common/toast";
import {topicUpdates} from "./topicUpdates";

const props = defineProps({
  post: Post,
  ticker: String,
  placeholder: String,
  reload: Function
});

const post = computed(() => props.post) as Ref<Post>;
const topic = ref('');
const content = ref('');
const saving = ref(false);
const router = useRouter();

const rootElement = ref<HTMLElement>();
const chromeElement = ref<HTMLElement>();
const toolsElement = ref<HTMLElement>();
const toolbarElement = ref<HTMLElement>();
const contextElement = ref<HTMLElement>();
const surfaceElement = ref<HTMLElement>();

const placeholderText = computed(() => props.placeholder || '내용');

watch(placeholderText, text => {
  surfaceElement.value?.style.setProperty('--nabi-placeholder', cssQuoted(text));
});

function cssQuoted(value: string): string {
  return `"${value.replace(/\\/g, '\\\\').replace(/"/g, '\\"').replace(/\r\n?|\n/g, '\\A ')}"`;
}

let nabi: Nabi | null = null;
let unmounts: (() => void)[] = [];

function validate(root: boolean): boolean {
  const errors: string[] = [];
  if (root && !topic.value.trim()) {
    errors.push('제목을 입력해 주세요.');
  }
  if (isBlankNote(content.value)) {
    errors.push('내용을 입력해 주세요.');
  }
  if (errors.length) {
    toast.error(errors.join('\n'));
    return false;
  }
  return true;
}

async function doSave() {
  const p = post.value;
  if (saving.value || !validate(p.root)) {
    return;
  }
  saving.value = true;
  try {
    if (p.root) await doSaveTopic(p);
    else await doSavePost(p);
  } catch {
    toast.error('글을 저장하지 못했습니다.');
  } finally {
    saving.value = false;
  }
}

function doSaveTopic(post: Post) {
  if (post.isNew) {
    return boardRemote.createTopic(props.ticker!!, topic.value, content.value).then(result => {
      if (result.success) {
        return router.replace(`/${props.ticker}/${result.data}`);
      } else {
        toast.error(result.messageNotNull);
      }
    });
  } else {
    return boardRemote.updateTopic(post.topicNo, topic.value, content.value).then(result => {
      if (result.success) {
        topicUpdates.publish(post.topicNo, {topic: topic.value});
        post.topic = topic.value;
        post.content = content.value;
        post.isEditMode = false;
      } else {
        toast.error(result.messageNotNull);
      }
    });
  }
}

function doSavePost(post: Post) {
  if (post.isNew) {
    return boardRemote.createPost(post.topicNo, content.value).then(result => {
      if (result.success) {
        (props.reload!!)();
        nabi?.setHtml('');
        content.value = '';
      } else {
        toast.error(result.messageNotNull);
      }
    });
  } else {
    return boardRemote.updatePost(post.postNo, content.value).then(result => {
      if (result.success) {
        post.content = content.value;
        post.isEditMode = false;
      } else {
        toast.error(result.messageNotNull);
      }
    });
  }
}

function doCancel() {
  if (post.value.isNewTopic) {
    router.push(`/${props.ticker}`);
  } else {
    post.value.isEditMode = false;
  }
}

onMounted(() => {
  topic.value = post.value.topic;
  content.value = post.value.content;

  const surface = surfaceElement.value!!;
  const built = createNabiWith(noteWings(), {
    locale: 'ko',
    ask: {
      message: text => window.alert(text),
      confirm: text => window.confirm(text),
    },
  });
  nabi = built.nabi;
  const registry = built.registry;

  nabi.setHtml(content.value);

  const editSurface = mountSurface({nabi, registry, root: surface, locale: 'ko', placeholder: placeholderText.value, onPasteUrl: resolveNoteLink});
  const settle = watchSettle(document, {surface});
  const shared = {nabi, registry, surface, settle, locale: 'ko'};

  const history = mountLocalHistory({nabi, storage: browserHistoryStorage(window)});
  let diff: DiffWingMount | null = null;

  const toolbar = mountToolbar({
    ...shared,
    root: toolbarElement.value!!,
    onHost: w => {
      if (w === 'localHistory') {
        openHistoryPanel({history, surface, locale: 'ko', sessionId: nabi!!.sessionId, render: renderRecord});
      } else if (w === 'diff') {
        diff?.open();
      }
    },
  });
  const context = mountContextToolbar({...shared, root: contextElement.value!!});
  const hints = mountHints({toolbar, context, root: chromeElement.value!!, surface});
  const viewTools = mountViewTools({
    nabi,
    surface,
    root: rootElement.value!!,
    container: toolsElement.value!!,
    locale: 'ko',
    onBody: body => {
      const viewer = attachViewer(body, {locale: 'ko'});
      return () => viewer.unmount();
    },
  });
  diff = mountDiffWing({nabi, registry, surface, locale: 'ko', merge: true});
  const sticky = mountSticky({nabi, root: rootElement.value!!, surface, chrome: chromeElement.value!!, settle});
  const picked = mountPickedMark({nabi, surface});

  const offChange = nabi.onChange(() => content.value = nabi!!.getHtml());
  if (!post.value.isNew) surface.focus({preventScroll: true});

  function renderRecord(record: {body: string}): string {
    try {
      return renderStoredHtml(JSON.parse(record.body), registry) ?? '';
    } catch {
      return '';
    }
  }

  unmounts = [
    offChange,
    () => diff?.unmount(),
    () => picked.unmount(),
    () => sticky.unmount(),
    () => viewTools.unmount(),
    () => hints.unmount(),
    () => context.unmount(),
    () => toolbar.unmount(),
    () => history.unmount(),
    () => settle.unmount(),
    () => editSurface.unmount(),
  ];
});

onBeforeUnmount(() => {
  for (const off of unmounts) {
    off();
  }
  unmounts = [];
  nabi = null;
});
</script>
