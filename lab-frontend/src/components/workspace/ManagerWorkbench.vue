<script setup>
import { computed } from 'vue'
import { ArrowRight, RefreshRight } from '@element-plus/icons-vue'
import { rowActions, actionNames, repairStatusNames } from '@/utils/workflow'
import StateEmpty from '@/components/common/StateEmpty.vue'
import StateError from '@/components/common/StateError.vue'
import StateLoading from '@/components/common/StateLoading.vue'
const props = defineProps({
  data: Object,
  errors: Object,
  loading: Boolean,
  repairsLoading: Boolean,
  repairStatus: Number,
  profile: Object,
  date: String,
  now: Number,
})
defineEmits(['refresh', 'repair-status', 'action'])
const deviceStates = computed(() => [
  ['可用', props.data.overview?.availableEquipmentCount, 'var(--success)'],
  ['已有预约', props.data.overview?.reservedEquipmentCount, 'var(--info)'],
  ['维修中', props.data.overview?.repairingEquipmentCount, 'var(--warning)'],
  ['已报废', props.data.overview?.scrappedEquipmentCount, 'var(--ink-400)'],
])
const healthTotal = computed(() =>
  deviceStates.value.reduce((sum, [, count]) => sum + Math.max(0, Number(count) || 0), 0),
)
const pendingReservationsTotal = computed(() =>
  props.errors?.reservations || props.loading ? null : props.data.reservations?.total,
)
const activeRepairsTotal = computed(() =>
  props.errors?.repairs || props.repairsLoading ? null : props.data.repairs?.total,
)
const number = (value) => (value == null ? '—' : Number(value).toLocaleString('zh-CN'))
const time = (value) => (value ? String(value).replace('T', ' ').slice(0, 16) : '未提供')
const actions = (row) => rowActions('repair', row, props.profile)
const actionable = (row) => actions(row).filter((action) => action !== 'records')
const repairStatusTone = (status) => (status === 0 ? 'status-pending' : 'status-active')
</script>
<template>
  <div class="workbench">
    <header class="workbench-heading">
      <div>
        <h1>运维工作台</h1>
        <p>{{ profile?.role === 'admin' ? '全校实验室' : '你负责的实验室' }}的预约审核与维修待办</p>
      </div>
      <div>
        <time>{{ date }}</time
        ><el-button :icon="RefreshRight" :loading="loading" @click="$emit('refresh')"
          >刷新数据</el-button
        >
      </div>
    </header>
    <nav class="workbench-summary" aria-label="管理概况与待办入口">
      <RouterLink
        to="/reservation-review?status=0"
        class="summary-card"
        :class="{ 'is-urgent': Number(pendingReservationsTotal) > 0 }"
      >
        <span class="summary-label">待审核预约</span>
        <div class="summary-value">
          <strong>{{ number(pendingReservationsTotal) }}</strong>
          <el-icon aria-hidden="true"><ArrowRight /></el-icon>
        </div>
      </RouterLink>
      <RouterLink
        :to="`/repairs?status=${repairStatus}`"
        class="summary-card"
        :class="{ 'is-urgent': repairStatus === 0 && Number(activeRepairsTotal) > 0 }"
      >
        <span class="summary-label">{{ repairStatusNames[repairStatus] }}工单</span>
        <div class="summary-value">
          <strong>{{ number(activeRepairsTotal) }}</strong>
          <el-icon aria-hidden="true"><ArrowRight /></el-icon>
        </div>
      </RouterLink>
      <RouterLink to="/equipment" class="summary-card">
        <span class="summary-label">设备总量</span>
        <div class="summary-value">
          <strong>{{
            errors.overview || loading ? '—' : number(data.overview?.equipmentCount)
          }}</strong>
          <el-icon aria-hidden="true"><ArrowRight /></el-icon>
        </div>
      </RouterLink>
      <small class="summary-scope">按当前账号管理范围展示</small>
    </nav>
    <div class="workbench-queues">
      <section class="workbench-queue" aria-labelledby="reservation-queue-heading">
        <header>
          <div>
            <div class="queue-heading-row">
              <h2 id="reservation-queue-heading">预约审核</h2>
              <span v-if="pendingReservationsTotal != null" class="queue-count">{{
                number(pendingReservationsTotal)
              }}</span>
            </div>
            <p>最近提交的待审核申请 · 最多 5 条</p>
          </div>
          <RouterLink to="/reservation-review?status=0">全部预约</RouterLink>
        </header>
        <StateLoading v-if="loading" :rows="3" compact />
        <StateError
          v-else-if="errors.reservations"
          :description="errors.reservations"
          compact
          @retry="$emit('refresh')"
        />
        <ol v-else-if="data.reservations?.records.length" class="workbench-records">
          <li v-for="row in data.reservations.records" :key="row.id">
            <div class="record-title">
              <h3>{{ row.equipmentName || `设备 #${row.equipmentId}` }}</h3>
              <span class="record-status status-pending">待审核</span>
            </div>
            <p v-if="row.labName" class="record-lab">{{ row.labName }}</p>
            <p class="reservation-period">
              <time>{{ time(row.startTime) }}</time
              ><span>至</span><time>{{ time(row.endTime) }}</time>
            </p>
            <p class="record-description">{{ row.purpose || '未填写用途' }}</p>
            <footer>
              <small>预约 #{{ row.id }} · 申请于 {{ time(row.applyTime) }}</small
              ><el-button
                v-if="rowActions('reservation', row, profile, now).includes('audit')"
                type="primary"
                plain
                @click="$emit('action', 'audit', row)"
                >审核预约</el-button
              >
              <small v-else>审核窗口已关闭，请刷新查看状态</small>
            </footer>
          </li>
        </ol>
        <StateEmpty
          v-else
          title="当前没有待审核预约"
          description="学生提交的新申请会显示在这里。"
          compact
        />
      </section>
      <section
        class="workbench-queue"
        aria-labelledby="repair-queue-heading"
        :aria-busy="repairsLoading"
      >
        <header>
          <div>
            <div class="queue-heading-row">
              <h2 id="repair-queue-heading">维修待办</h2>
              <span v-if="activeRepairsTotal != null" class="queue-count">{{
                number(activeRepairsTotal)
              }}</span>
            </div>
            <p>所选状态最近提交的工单 · 最多 5 条</p>
          </div>
          <RouterLink :to="`/repairs?status=${repairStatus}`">全部工单</RouterLink>
        </header>
        <el-radio-group
          class="repair-queue-tabs"
          :model-value="repairStatus"
          aria-label="工单状态"
          @update:model-value="$emit('repair-status', $event)"
          ><el-radio-button
            v-for="(label, index) in repairStatusNames.slice(0, 3)"
            :key="index"
            :value="index"
            >{{ label }}</el-radio-button
          ></el-radio-group
        >
        <StateLoading v-if="repairsLoading" :rows="3" compact />
        <StateError
          v-else-if="errors.repairs"
          :description="errors.repairs"
          compact
          @retry="$emit('repair-status', repairStatus)"
        />
        <ol v-else-if="data.repairs?.records.length" class="workbench-records">
          <li v-for="row in data.repairs.records" :key="row.id">
            <div class="record-title">
              <h3>{{ row.equipmentName || `设备 #${row.equipmentId}` }}</h3>
              <span class="record-status" :class="repairStatusTone(row.status)">{{
                repairStatusNames[row.status]
              }}</span>
            </div>
            <p v-if="row.labName" class="record-lab">{{ row.labName }}</p>
            <p class="record-description">{{ row.description }}</p>
            <p class="record-time">报修于 {{ time(row.createTime) }}</p>
            <p v-if="[1, 2].includes(row.status) && !actionable(row).length" class="handler-note">
              由处理人 ID {{ row.handlerId || '未提供' }} 继续处理
            </p>
            <footer>
              <el-button text class="detail-link" @click="$emit('action', 'records', row)"
                >工单详情</el-button
              >
              <div class="record-actions">
                <el-button
                  v-for="action in actionable(row)"
                  :key="action"
                  type="primary"
                  plain
                  @click="$emit('action', action, row)"
                  >{{ actionNames[action] }}</el-button
                >
              </div>
            </footer>
          </li>
        </ol>
        <StateEmpty
          v-else
          :title="`当前没有${repairStatusNames[repairStatus]}工单`"
          description="可切换其他状态，或进入工单中心查看全部记录。"
          compact
        />
      </section>
    </div>
    <section class="workbench-health" aria-labelledby="device-health-heading">
      <header>
        <h2 id="device-health-heading">设备状态快照</h2>
        <RouterLink to="/stats">统计分析</RouterLink>
      </header>
      <StateError
        v-if="errors.overview"
        :description="errors.overview"
        compact
        @retry="$emit('refresh')"
      />
      <template v-else>
        <div v-if="!loading && healthTotal > 0" class="health-bar" aria-hidden="true">
          <span
            v-for="[label, value, color] in deviceStates"
            :key="label"
            :style="{ flexGrow: Math.max(0, Number(value) || 0), background: color }"
          />
        </div>
        <ul>
          <li v-for="[label, value, color] in deviceStates" :key="label">
            <i :style="{ background: color }" />{{ label
            }}<strong>{{ loading ? '—' : number(value) }}</strong>
          </li>
        </ul>
        <p>
          已有预约的设备仍可申请其他空闲时段。此处是当前设备状态，不代表所有时段的可用性。
        </p></template
      >
    </section>
  </div>
</template>
<style scoped>
.workbench {
  display: grid;
  gap: var(--sp-2);
}
.workbench-heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--sp-2);
}
.workbench-heading h1 {
  font-size: var(--fs-xl);
  color: var(--ink-900);
  margin: 0;
  line-height: 1.4;
}
.workbench-heading p {
  margin: var(--sp-1) 0 0;
  line-height: 1.6;
}
.workbench-heading > div:last-child {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
.workbench-heading time {
  font-size: var(--fs-xs);
  color: var(--ink-500);
}
.workbench-summary {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--sp-2);
  align-items: stretch;
}
.summary-card {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 6px;
  padding: 12px var(--sp-2);
  background: var(--surface);
  border: 1px solid var(--line);
  border-left: 3px solid var(--brand-500);
  border-radius: var(--r-sm);
  color: inherit;
  text-decoration: none;
  transition:
    border-color 160ms var(--motion-ease),
    background-color 160ms var(--motion-ease);
}
.summary-card.is-urgent {
  border-left-color: var(--warning);
}
.summary-card:hover {
  border-color: var(--brand-300);
  background: var(--brand-50);
}
.summary-card:focus-visible {
  outline: 2px solid var(--brand-600);
  outline-offset: 2px;
}
.summary-label {
  font-size: var(--fs-xs);
  color: var(--ink-500);
}
.summary-value {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-1);
}
.summary-value strong {
  font-size: var(--fs-lg);
  color: var(--ink-900);
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
}
.summary-value .el-icon {
  color: var(--brand-600);
  font-size: var(--fs-sm);
}
.summary-scope {
  grid-column: 1 / -1;
  color: var(--ink-500);
  font-size: var(--fs-xs);
  margin-top: -8px;
}
.workbench-queues {
  display: grid;
  grid-template-columns: 1fr 1fr;
  align-items: start;
  gap: var(--sp-2);
}
.workbench-queue,
.workbench-health {
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  min-width: 0;
}
.workbench-queue > header,
.workbench-health > header {
  display: flex;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: var(--sp-2);
  align-items: baseline;
}
.queue-heading-row {
  display: flex;
  align-items: center;
  gap: var(--sp-1);
}
.queue-count {
  padding: 1px 8px;
  border-radius: var(--r-pill);
  background: var(--brand-100);
  color: var(--brand-700);
  font-size: var(--fs-xs);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
h2 {
  margin: 0;
  font-size: var(--fs-lg);
  color: var(--ink-900);
}
.workbench-queue header p {
  font-size: var(--fs-xs);
  line-height: 1.6;
  color: var(--ink-500);
  margin: 4px 0 0;
}
header a {
  flex-shrink: 0;
  color: var(--brand-600);
  font-size: var(--fs-sm);
  border-radius: 4px;
}
header a:focus-visible {
  outline: 2px solid var(--brand-600);
  outline-offset: 2px;
}
.workbench-records {
  margin: 0;
  list-style: none;
  padding: 0;
}
.workbench-records li {
  border-top: 1px solid var(--line);
  padding: var(--sp-2);
}
.record-title {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: var(--sp-1);
  align-items: center;
}
h3 {
  font-size: var(--fs-md);
  color: var(--ink-900);
  margin: 0;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.record-status {
  padding: 1px 9px;
  border-radius: var(--r-pill);
  font-size: var(--fs-xs);
  font-weight: 500;
  line-height: 1.7;
  white-space: nowrap;
}
.status-pending {
  background: var(--warning-soft);
  color: var(--warning);
}
.status-active {
  background: var(--info-soft);
  color: var(--info);
}
.workbench-records p {
  margin: var(--sp-1) 0;
  line-height: 1.65;
  font-size: var(--fs-sm);
}
.record-lab,
.record-time {
  color: var(--ink-500);
}
.reservation-period {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 0 6px;
  padding: 4px 10px;
  background: var(--canvas);
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  color: var(--ink-900);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}
.record-description {
  overflow-wrap: anywhere;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-1);
  margin-top: var(--sp-1);
}
footer small {
  color: var(--ink-500);
  font-size: var(--fs-xs);
  font-variant-numeric: tabular-nums;
}
.detail-link {
  padding-inline: 8px;
  margin-left: -8px;
}
.record-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-1);
}
footer .el-button + .el-button {
  margin-left: 0;
}
.repair-queue-tabs {
  margin: 0 var(--sp-2) var(--sp-2);
}
.handler-note {
  color: var(--ink-500);
}
.health-bar {
  display: flex;
  height: 10px;
  gap: 2px;
  margin: 0 var(--sp-2) var(--sp-2);
  border-radius: var(--r-pill);
  overflow: hidden;
  background: var(--surface-muted);
}
.health-bar span {
  flex-basis: 0;
  min-width: 0;
}
.workbench-health ul {
  list-style: none;
  padding: 0 var(--sp-2);
  margin: 0;
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-2) var(--sp-4);
}
.workbench-health li {
  display: flex;
  align-items: center;
  gap: var(--sp-1);
}
.workbench-health i {
  width: 8px;
  height: 8px;
  border-radius: var(--r-round);
}
.workbench-health strong {
  color: var(--ink-900);
  font-variant-numeric: tabular-nums;
}
.workbench-health > p {
  margin: var(--sp-2);
  color: var(--ink-500);
  font-size: var(--fs-xs);
  line-height: 1.7;
}
@media (max-width: 1199px) {
  .workbench-queues {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 699px) {
  .workbench-heading {
    align-items: flex-start;
  }
  .workbench-heading > div:last-child time {
    display: none;
  }
  .workbench-heading > div:last-child {
    flex-shrink: 0;
  }
  .workbench-summary {
    grid-template-columns: 1fr;
    gap: var(--sp-1);
  }
  .summary-scope {
    margin-top: 0;
  }
  .workbench-health li {
    min-width: 110px;
  }
  header a {
    display: inline-flex;
    align-items: center;
    min-height: 44px;
  }
  .repair-queue-tabs :deep(.el-radio-button__inner) {
    min-height: 44px;
    display: inline-flex;
    align-items: center;
  }
}
@media (prefers-reduced-motion: reduce) {
  .summary-card {
    transition: none;
  }
}
</style>
