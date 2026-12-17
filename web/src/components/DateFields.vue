<script setup lang="ts">
import type { DateRange } from '../utils/calendar'
const range = defineModel<DateRange>({ required: true })
</script>

<template>
  <div class="dates" role="group" aria-label="北京时间">
    <input type="date" class="input" aria-label="开始日期" v-model="range.start" />
    <span>至</span>
    <input type="date" class="input" aria-label="结束日期" v-model="range.end" />
  </div>
</template>

<style scoped>
.dates { display: flex; align-items: center; gap: 7px; color: var(--dim); font-size: 12px; min-width: 0; max-width: 100%; }
.dates input { padding-inline: 8px; min-height: 38px; flex: 1; }
@media(max-width: 600px) { .dates { width: 100%; } }
</style>
