<script setup lang="ts">
import { ref } from 'vue'
import { Moon, Sun } from 'lucide-vue-next'

const key = 'metatrace.appearance'
const dark = ref(localStorage.getItem(key) === 'dark')
function apply() {
  document.documentElement.dataset.theme = dark.value ? 'dark' : 'light'
}
function toggle() {
  dark.value = !dark.value
  apply()
  localStorage.setItem(key, dark.value ? 'dark' : 'light')
}
apply()
</script>

<template>
  <button class="icon-button theme-button" type="button" @click="toggle"
          :aria-label="dark ? '切换到浅色' : '切换到深色'" :title="dark ? '切换到浅色' : '切换到深色'">
    <Sun v-if="dark" /><Moon v-else />
  </button>
</template>
