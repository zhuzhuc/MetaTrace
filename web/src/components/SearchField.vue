<script setup lang="ts">
import { ref } from 'vue'
import { Search, X } from 'lucide-vue-next'

defineProps<{ placeholder: string }>()
const value = defineModel<string>({ required: true })
const emit = defineEmits<{ search: [] }>()
const input = ref<HTMLInputElement>()
function clear() {
  if (!value.value) return
  value.value = ''
  input.value?.focus()
  emit('search')
}
</script>

<template>
  <div class="search-box">
    <Search aria-hidden="true" />
    <input ref="input" v-model="value" :placeholder="placeholder" :aria-label="placeholder"
           @keydown.enter.prevent="!$event.isComposing && emit('search')" @keydown.esc.stop="clear" />
    <button v-if="value" type="button" aria-label="清空搜索" @click="clear"><X /></button>
  </div>
</template>

<style scoped>
.search-box:focus-within > svg { color:var(--accent); }
button { padding:4px; background:var(--rail); border-radius:50%; display:grid; animation:pop .2s var(--spring); }
button:hover { background:var(--blue-bg); }
button svg { width:13px; height:13px; }
</style>
