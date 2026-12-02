<script setup>
import { computed, shallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'
import { copyText } from '@/utils/clipboard'

const traceId = shallowRef('')
const queriedId = shallowRef('')
const events = shallowRef(null)
const busy = shallowRef(false)
const errorMessage = shallowRef('')
const canSearch = computed(() => /^[A-Za-z0-9_-]{1,64}$/.test(traceId.value.trim()))
const eventLabels = {
  gateway_rate_limited: '助手入口限流',
  upstream_dispatched: '已请求模型服务',
  upstream_response: '模型服务已响应',
  upstream_timeout: '等待模型服务超时',
}

async function search() {
  if (busy.value || !canSearch.value) return
  const id = traceId.value.trim()
  busy.value = true
  events.value = null
  errorMessage.value = ''
  try {
    events.value = await request({
      url: '/assistant/diagnostics/events',
      params: { traceId: id },
      silent: true,
    })
    queriedId.value = id
  } catch (error) {
    errorMessage.value = error.message || '查询失败，请重试'
  } finally {
    busy.value = false
  }
}

async function copyEvidence() {
  const jsonl = events.value
    .map((event) => `inferops.assistant - INFEROPS_AI_EVENT ${JSON.stringify(event)}`)
    .join('\n')
  try {
    await copyText(jsonl)
    ElMessage.success('证据已复制')
  } catch (error) {
    ElMessage.warning(error.message)
  }
}
</script>

<template>
  <main class="page-stack">
    <header class="page-heading">
      <div>
        <h1>AI 运维诊断</h1>
        <p class="page-description">按操作助手的请求编号查询近期模型调用事件。</p>
      </div>
    </header>
    <section class="surface-card diagnostics">
      <el-form label-position="top" @submit.prevent="search">
        <el-form-item label="请求编号">
          <el-input v-model="traceId" :maxlength="64" :disabled="busy" autocomplete="off" />
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="busy" :disabled="!canSearch">
          查询事件
        </el-button>
      </el-form>
      <el-alert v-if="errorMessage" :title="errorMessage" type="error" :closable="false" />
      <template v-if="events">
        <p class="diagnostic-id">查询编号 {{ queriedId }}</p>
        <el-empty v-if="!events.length" description="近期记录中未找到此编号的助手事件" />
        <template v-else>
          <el-table :data="events">
            <el-table-column prop="timestamp" label="时间（UTC）" min-width="220" />
            <el-table-column label="事件" min-width="140">
              <template #default="{ row }">{{ eventLabels[row.event] || row.event }}</template>
            </el-table-column>
            <el-table-column label="HTTP 状态" min-width="100">
              <template #default="{ row }">{{ row.status ?? '—' }}</template>
            </el-table-column>
          </el-table>
          <el-button @click="copyEvidence">复制证据</el-button>
        </template>
      </template>
      <p class="page-description">复制证据后，可在本机 InferOps 中查看手册引用。</p>
      <p><a href="http://127.0.0.1:8765/trace/" target="_blank" rel="noopener noreferrer">打开本机 InferOps</a></p>
    </section>
  </main>
</template>

<style scoped>
.diagnostics {
  display: grid;
  gap: 16px;
  padding: 24px;
}
.diagnostics .el-form {
  max-width: 440px;
}
.diagnostics .el-button {
  justify-self: start;
}
.diagnostic-id {
  overflow-wrap: anywhere;
}
@media (max-width: 600px) {
  .diagnostics {
    padding: 16px;
  }
}
</style>
