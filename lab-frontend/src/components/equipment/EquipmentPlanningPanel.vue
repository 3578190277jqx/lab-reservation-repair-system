<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { rowActions } from '@/utils/workflow'
import WorkflowDialog from '@/components/WorkflowDialog.vue'
import ReservationSchedule from '@/components/ReservationSchedule.vue'
const props = defineProps({
  equipment: Object,
  profile: Object,
  booking: Object,
  schedule: Object,
  submitted: Object,
})
defineEmits(['report', 'cancel-booking'])
const statusNames = ['可用', '已有预约', '维修中', '已报废']
const actions = computed(() => rowActions('equipment', props.equipment, props.profile))
const blocked = computed(() => props.schedule.schedule.value?.bookable === false)
const bookingForm = ref(null)
const receiptPanel = ref(null)
watch(
  () => props.submitted,
  (receipt) => {
    if (receipt) receiptPanel.value?.focus()
  },
  { flush: 'post' },
)
async function selectRange(times) {
  const { booking, equipment } = props
  if (blocked.value || !actions.value.includes('apply')) return
  if (!booking.visible.value) booking.open('apply', equipment)
  if (!booking.useReservationRange(times)) return
  await nextTick()
  bookingForm.value?.focus()
}
</script>
<template>
  <div class="planning-content">
    <section
      v-if="submitted && !booking.visible.value"
      ref="receiptPanel"
      tabindex="-1"
      aria-label="预约提交结果"
      class="booking-receipt"
    >
      <div role="status">
        <strong>预约申请已提交</strong>
        <p v-if="submitted.id">预约编号 #{{ submitted.id }}</p>
        <p v-else>审核进度可在「我的预约」查看。</p>
      </div>
      <div class="receipt-actions">
        <RouterLink
          v-if="submitted.id"
          :to="{ name: 'reservations', query: { reservationId: submitted.id } }"
          >查看本次预约</RouterLink
        >
        <RouterLink to="/reservations">前往我的预约</RouterLink>
      </div>
    </section>
    <header class="planning-header">
      <div class="planning-title-row">
        <div>
          <p class="planning-context">所选设备</p>
          <h2>{{ equipment.name }}</h2>
        </div>
        <span class="planning-state" :class="`state-${equipment.status}`">
          <i class="state-dot" aria-hidden="true" />{{
            statusNames[equipment.status] || '状态未登记'
          }}
        </span>
      </div>
      <p class="planning-location">
        {{ equipment.labName || `实验室 #${equipment.labId}`
        }}<template v-if="equipment.labLocation"> · {{ equipment.labLocation }}</template>
      </p>
    </header>
    <details class="device-details">
      <summary>设备资料</summary>
      <dl>
        <dt>型号</dt>
        <dd>{{ equipment.model || '未登记' }}</dd>
        <dt>编号</dt>
        <dd>{{ equipment.equipmentCode || equipment.id }}</dd>
        <dt>说明</dt>
        <dd>{{ equipment.description || '未登记' }}</dd>
        <dt>位置</dt>
        <dd>{{ equipment.labLocation || '未登记' }}</dd>
        <dt>厂商</dt>
        <dd>{{ equipment.manufacturer || '未登记' }}</dd>
        <dt>购置</dt>
        <dd>{{ equipment.purchaseDate || '未登记' }}</dd>
      </dl>
    </details>
    <div v-if="!booking.visible.value" class="planning-cta">
      <el-button
        v-if="actions.includes('apply')"
        type="primary"
        class="booking-entry"
        :disabled="blocked"
        @click="booking.open('apply', equipment)"
        >申请这台设备</el-button
      >
      <p class="planning-rule">
        {{
          actions.includes('apply')
            ? '已有预约也可申请其他空闲时段，最终以提交时的冲突检查为准。'
            : equipment.status === 2
              ? '设备维修中，暂不能申请预约。'
              : '该设备当前不支持预约。'
        }}
      </p>
    </div>
    <div v-if="booking.visible.value" ref="bookingForm" tabindex="-1" aria-label="预约表单">
      <WorkflowDialog
        :controller="booking"
        inline
        hide-schedule
        @close-request="$emit('cancel-booking')"
      />
    </div>
    <ReservationSchedule
      :equipment-id="equipment.id"
      :controller="schedule"
      :can-select="actions.includes('apply')"
      :selection-locked="booking.busy.value || booking.uploading.value"
      @select-range="selectRange"
    />
    <el-button
      v-if="actions.includes('submit')"
      text
      class="report-entry"
      :disabled="booking.busy.value"
      @click="$emit('report', equipment)"
      >发现故障？提交报修</el-button
    >
  </div>
</template>
<style scoped>
.planning-content {
  min-width: 0;
}
.booking-receipt {
  margin-bottom: var(--sp-2);
  padding: var(--sp-2);
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: var(--success-soft);
  color: var(--ink-900);
}
.booking-receipt p {
  margin: 4px 0 8px;
}
.receipt-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}
.planning-header {
  margin-bottom: var(--sp-1);
}
.planning-title-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-1);
}
.planning-title-row > div {
  min-width: 0;
}
header h2 {
  margin: 2px 0 4px;
  font-size: var(--fs-lg);
  color: var(--ink-900);
  line-height: 1.35;
  overflow-wrap: anywhere;
}
.planning-context {
  margin: 0;
  color: var(--ink-500);
  font-size: var(--fs-xs);
}
.planning-location {
  margin: 0;
  color: var(--ink-500);
  font-size: var(--fs-sm);
  line-height: 1.5;
}
.planning-state {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 10px;
  border-radius: var(--r-pill);
  font-size: var(--fs-xs);
  font-weight: 500;
  line-height: 1.7;
  background: var(--surface-muted);
  color: var(--ink-500);
  white-space: nowrap;
}
.state-dot {
  width: 6px;
  height: 6px;
  border-radius: var(--r-round);
  background: currentColor;
}
.state-0 {
  background: var(--success-soft);
  color: var(--success);
}
.state-1 {
  background: var(--info-soft);
  color: var(--info);
}
.state-2 {
  background: var(--warning-soft);
  color: var(--warning);
}
.device-details {
  margin-bottom: var(--sp-2);
  padding: 4px 0 var(--sp-1);
  border-bottom: 1px solid var(--line);
}
summary {
  cursor: pointer;
  color: var(--brand-600);
  font-size: var(--fs-sm);
  line-height: 1.8;
  border-radius: 4px;
}
summary:focus-visible {
  outline: 2px solid var(--brand-600);
  outline-offset: 2px;
}
dl {
  display: grid;
  grid-template-columns: 40px 1fr;
  gap: 4px var(--sp-1);
  margin: var(--sp-1) 0 0;
  font-size: var(--fs-sm);
  line-height: 1.6;
}
dt {
  color: var(--ink-500);
}
dd {
  margin: 0;
  overflow-wrap: anywhere;
}
.planning-cta {
  margin-bottom: var(--sp-2);
}
.booking-entry {
  width: 100%;
  min-height: 40px;
}
.planning-rule {
  margin: var(--sp-1) 0 0;
  font-size: var(--fs-xs);
  color: var(--ink-500);
  line-height: 1.6;
}
.report-entry {
  margin: var(--sp-1) 0 0;
  padding-inline: 8px;
  margin-left: -8px;
  white-space: normal;
  min-height: 40px;
}
</style>
