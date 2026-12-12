<script setup>
import { computed } from 'vue'
import { useReservationSchedule } from '@/composables/useReservationSchedule'
import { beijingTime, reservationTimeError, suggestReservationRange } from '@/utils/workflow'
const props = defineProps({
  equipmentId: [String, Number],
  startTime: String,
  endTime: String,
  refreshKey: Number,
  controller: Object,
  canSelect: Boolean,
  selectionLocked: Boolean,
})
const emit = defineEmits(['select-range'])
const { date, schedule, loading, error, conflict, selected, checkedAt, load } =
  props.controller || useReservationSchedule(props)
const dayLength = 86400000
const dayStart = computed(() => beijingTime(`${date.value} 00:00:00`))
const dayEnd = computed(() => dayStart.value + dayLength)
function barStyle(start, end) {
  return {
    left: `${((start - dayStart.value) / dayLength) * 100}%`,
    width: `${((end - start) / dayLength) * 100}%`,
  }
}
const intervals = computed(() =>
  (schedule.value?.slots || [])
    .map((slot) => ({
      start: Math.max(dayStart.value, beijingTime(slot.startTime)),
      end: Math.min(dayEnd.value, beijingTime(slot.endTime)),
    }))
    .sort((a, b) => a.start - b.start),
)
const available = computed(() => {
  if (!schedule.value?.bookable || schedule.value.truncated) return []
  if (intervals.value.some(({ start, end }) => !(start < end))) return []
  const ranges = []
  let cursor = Math.max(dayStart.value, Math.ceil(checkedAt.value / 1000) * 1000)
  for (const { start, end } of intervals.value) {
    if (cursor < start) ranges.push({ start: cursor, end: start })
    cursor = Math.max(cursor, end)
  }
  if (cursor < dayEnd.value) ranges.push({ start: cursor, end: dayEnd.value })
  return ranges.map((range) => ({
    ...range,
    suggestion: props.canSelect
      ? suggestReservationRange(range.start, range.end, checkedAt.value)
      : null,
  }))
})
function selectRange(times) {
  if (props.selectionLocked || loading.value || !schedule.value) return
  if (reservationTimeError(times)) {
    load()
    return
  }
  emit('select-range', times)
}
const selectedBar = computed(() => {
  if (!selected.value) return null
  const start = Math.max(dayStart.value, selected.value.start)
  const end = Math.min(dayEnd.value, selected.value.end)
  return start < end ? barStyle(start, end) : null
})
function timeLabel(time) {
  if (time === dayEnd.value) return '24:00'
  return new Date(time + 28800000).toISOString().slice(11, 19).replace(/:00$/, '')
}
// 排期接口不暴露预约 ID；相同匿名时段以出现次数区分，避免重复 key。
const keyedSlots = computed(() => {
  const occurrences = new Map()
  return (schedule.value?.slots || []).map((slot) => {
    const identity = JSON.stringify([slot.startTime, slot.endTime, slot.status])
    const occurrence = occurrences.get(identity) || 0
    occurrences.set(identity, occurrence + 1)
    return { slot, key: JSON.stringify([identity, occurrence]) }
  })
})
</script>
<template>
  <section class="schedule-panel" aria-label="设备占用时段" :aria-busy="loading">
    <div class="schedule-toolbar">
      <strong>设备占用时段</strong>
      <div class="schedule-controls">
        <el-date-picker
          v-model="date"
          type="date"
          value-format="YYYY-MM-DD"
          :clearable="false"
          aria-label="查看占用日期"
        /><el-button :loading="loading" :disabled="!equipmentId" @click="load">刷新</el-button>
      </div>
    </div>
    <p class="schedule-hint">
      北京时间。待审核也占用时段；支持相邻预约，结束时间等于下一条开始时间时不冲突。
    </p>
    <p v-if="!equipmentId">请先选择设备。</p>
    <div v-else-if="loading" class="schedule-state">
      <p role="status">正在查询排期…</p>
      <el-skeleton :rows="2" aria-hidden="true" />
    </div>
    <div v-else-if="error" role="alert">
      <el-alert :title="error" type="warning" :closable="false" /><el-button
        class="schedule-retry"
        @click="load"
        >重试排期</el-button
      >
    </div>
    <template v-else-if="schedule">
      <el-alert
        v-if="!schedule.bookable"
        :title="schedule.reason"
        type="warning"
        :closable="false"
      />
      <el-alert
        v-if="conflict"
        title="所选时间与已显示的预约重叠，请调整时间或刷新排期。"
        type="warning"
        :closable="false"
      />
      <div class="schedule-legend" aria-label="时段图例">
        <el-tag type="success" effect="plain" size="small">可预约</el-tag>
        <el-tag type="info" effect="dark" size="small">已占用</el-tag>
        <el-tag type="primary" effect="dark" size="small">当前选择</el-tag>
      </div>
      <div class="schedule-scale" aria-hidden="true">
        <span>00:00</span><span>06:00</span><span>12:00</span><span>18:00</span><span>24:00</span>
      </div>
      <div class="slot-track" aria-hidden="true">
        <span
          v-for="range in available"
          :key="range.start"
          class="free-bar"
          :style="barStyle(range.start, range.end)"
        />
        <span
          v-for="({ start, end }, index) in intervals"
          :key="index"
          class="occupied-bar"
          :style="barStyle(start, end)"
        />
        <span v-if="selectedBar" class="selected-bar" :style="selectedBar" />
      </div>
      <p v-if="selected" class="selected-slot">
        <strong>当前选择</strong> {{ selected.startTime }} 至 {{ selected.endTime }}
        <span v-if="!selectedBar">（不在当前查看日期）</span>
      </p>
      <div v-if="available.length" class="schedule-availability">
        <p class="slot-group-title">
          <strong>可预约时段</strong><span>{{ available.length }} 段</span>
        </p>
        <ul class="schedule-slots">
          <li v-for="{ start, end, suggestion } in available" :key="start">
            <span class="slot-time">{{ timeLabel(start) }} 至 {{ timeLabel(end) }}</span>
            <el-button
              v-if="suggestion"
              class="slot-select"
              size="small"
              :disabled="selectionLocked"
              :aria-label="`选用 ${suggestion[0].slice(11, 16)} 开始的30分钟`"
              @click="selectRange(suggestion)"
              >选用30分钟</el-button
            >
            <el-tag v-else type="success" effect="plain" size="small">可预约</el-tag>
          </li>
        </ul>
        <p v-if="canSelect" class="schedule-hint">选用后会填入空档内的前30分钟，提交前可调整。</p>
      </div>
      <p v-else-if="!schedule.truncated" class="schedule-state" role="status">
        该日期暂无可预约时段，请查看其他日期或刷新排期。
      </p>
      <div v-if="schedule.slots.length" class="schedule-occupied">
        <p class="slot-group-title">
          <strong>已占用时段</strong><span>{{ schedule.slots.length }} 条</span>
        </p>
        <ul class="schedule-slots occupied-slots" aria-label="已占用时段">
          <li v-for="{ slot, key } in keyedSlots" :key="key">
            <span class="slot-time">{{ slot.startTime }} 至 {{ slot.endTime }}</span
            ><el-tag type="info" size="small">{{
              slot.status === 0 ? '已占用 · 待审核' : '已占用 · 已通过'
            }}</el-tag>
          </li>
        </ul>
      </div>
      <p v-else class="schedule-empty">该日期暂无待审核或已通过预约。</p>
      <p v-if="schedule.truncated" class="schedule-warning">
        记录较多，仅显示前200条，未显示时段不代表空闲。
      </p>
    </template>
    <p class="schedule-hint">
      这里只展示所选日期的占用快照。跨日申请请分别查看各日期，最终以提交时的检查为准。
    </p>
  </section>
</template>
<style scoped>
.schedule-panel {
  padding: var(--sp-2);
  margin-bottom: var(--sp-2);
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: var(--canvas);
}
@media (max-width: 600px) {
  .slot-select {
    min-height: 44px;
  }
}
.schedule-toolbar {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: var(--sp-1);
  align-items: center;
}
.schedule-toolbar strong {
  color: var(--ink-900);
  font-size: var(--fs-md);
}
.schedule-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-1);
}
.schedule-toolbar :deep(.el-date-editor) {
  width: 156px;
  max-width: 100%;
}
.schedule-hint {
  font-size: var(--fs-xs);
  line-height: 1.6;
  color: var(--ink-500);
  margin: var(--sp-1) 0;
}
.slot-group-title {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin: var(--sp-1) 0 4px;
  font-size: var(--fs-sm);
  color: var(--ink-900);
}
.slot-group-title span {
  font-size: var(--fs-xs);
  color: var(--ink-500);
  font-variant-numeric: tabular-nums;
}
.schedule-empty {
  margin: var(--sp-1) 0;
  font-size: var(--fs-sm);
  color: var(--ink-500);
}
.schedule-slots {
  list-style: none;
  padding: 0;
  margin: 0;
  max-height: 220px;
  overflow: auto;
}
.schedule-slots li {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-1);
  padding: 6px 0;
  border-bottom: 1px solid var(--line);
  font-size: var(--fs-sm);
}
.schedule-slots li:last-child {
  border-bottom: 0;
}
.slot-time {
  flex: 1 1 140px;
  font-variant-numeric: tabular-nums;
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.schedule-scale {
  display: flex;
  justify-content: space-between;
  margin-top: var(--sp-1);
  color: var(--ink-500);
  font-size: var(--fs-xs);
  font-variant-numeric: tabular-nums;
}
.schedule-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: var(--sp-1);
}
.schedule-state,
.selected-slot,
.schedule-availability,
.schedule-occupied {
  margin: var(--sp-1) 0;
  font-size: var(--fs-sm);
  overflow-wrap: anywhere;
}
.selected-slot {
  padding: var(--sp-1);
  border-radius: 0 var(--r-sm) var(--r-sm) 0;
  background: var(--el-color-primary-light-9);
  border-inline-start: 3px solid var(--el-color-primary);
}
.slot-track {
  position: relative;
  height: 18px;
  width: 100%;
  margin-top: 4px;
  background: var(--surface-muted);
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  overflow: hidden;
}
.slot-track span {
  position: absolute;
  bottom: 0;
  height: 10px;
}
.free-bar {
  background: var(--brand-300);
}
.occupied-bar {
  background: var(--ink-500);
}
.slot-track .selected-bar {
  top: 0;
  height: 6px;
  background: var(--brand-700);
}
.schedule-warning {
  color: var(--warning);
  font-size: var(--fs-sm);
  line-height: 1.7;
}
.schedule-retry {
  margin-top: var(--sp-1);
}
</style>
