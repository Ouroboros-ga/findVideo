import test from 'node:test'
import assert from 'node:assert/strict'
import { readdirSync, readFileSync } from 'node:fs'
import { registerHooks } from 'node:module'
import { resolve, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

import {
  DEFAULT_TOOL_LIMITS,
  canonicalizeArgs,
  classifyTool,
  createToolRegistry,
  createWriteLock,
  normalizeToolError,
  resolveToolLimits,
  truncateToolOutput,
} from '../app/src/main/assets/bridge/tool_registry.mjs'

const here = dirname(fileURLToPath(import.meta.url))
const bridgeDir = resolve(here, '../app/src/main/assets/bridge')
const harnessFile = resolve(here, '../app/src/main/java/com/liulian/writing/agent/runtime/Harness.kt')

test('default limits and overrides match Phase 1 spec', () => {
  assert.equal(DEFAULT_TOOL_LIMITS.readBudget, 48)
  assert.equal(DEFAULT_TOOL_LIMITS.writeBudget, 20)
  assert.equal(DEFAULT_TOOL_LIMITS.totalBudget, 60)
  assert.equal(DEFAULT_TOOL_LIMITS.softWarnRemaining, 2)
  assert.equal(DEFAULT_TOOL_LIMITS.doomLoopThreshold, 3)
  assert.equal(DEFAULT_TOOL_LIMITS.maxOutputChars, 16384)

  const custom = resolveToolLimits({ readBudget: 10, writeBudget: 5, totalBudget: 12, maxOutputChars: 8192 })
  assert.equal(custom.readBudget, 10)
  assert.equal(custom.writeBudget, 5)
  assert.equal(custom.totalBudget, 12)
  assert.equal(custom.maxOutputChars, 8192)
  assert.equal(resolveToolLimits({ readBudget: -1, totalBudget: 'bad' }).readBudget, 48)
})

test('classifyTool separates read-only tools from write/side-effect tools', () => {
  for (const name of ['read_chapter', 'list_chapters', 'search_book', 'read_notes', 'list_files', 'read_file', 'skill', 'mcp_read_book', 'mcp_app_state', 'mcp_word_repetition']) {
    assert.equal(classifyTool(name), 'read', name)
  }
  for (const name of ['write_file', 'edit_file', 'mcp_write_book', 'mcp_write_catalog', 'mcp_set_preferences', 'mcp_subagent', 'mcp_0_0_external']) {
    assert.equal(classifyTool(name), 'write', name)
  }
  assert.equal(classifyTool('mcp_0_0_custom_read', { readOnly: true }), 'read')
  assert.equal(classifyTool('read_chapter', { category: 'write' }), 'write')
})

test('tiered budget attaches soft convergence notice and returns structured soft-limit error without throwing', async () => {
  const traces = []
  const registry = createToolRegistry({
    limits: { readBudget: 3, writeBudget: 2, totalBudget: 4, softWarnRemaining: 2 },
    emit: (type, value) => { if (type === 'trace') traces.push(value) },
  })
  const readTool = registry.wrap({
    name: 'read_chapter',
    description: 'read',
    parameters: { type: 'object', properties: {} },
    read: async ({ offset }) => ({ text: `chunk-${offset}` }),
    label: ({ offset }) => `查阅偏移 ${offset}`,
  })
  const writeTool = registry.wrap({
    name: 'write_file',
    description: 'write',
    parameters: { type: 'object', properties: {} },
    read: async ({ name }) => ({ saved: name }),
    label: ({ name }) => `生成 ${name}`,
  })

  // 1st read: readRem=2 <= 2 -> soft convergence notice attached
  const r1 = await readTool.execute({ offset: 0 })
  assert.equal(r1.text, 'chunk-0')
  assert.match(r1._budgetNotice, /剩余 2 次/)

  // 2nd read: readRem=1
  const r2 = await readTool.execute({ offset: 1 })
  assert.match(r2._budgetNotice, /剩余 1 次/)

  // 3rd read: readRem=0
  const r3 = await readTool.execute({ offset: 2 })
  assert.match(r3._budgetNotice, /剩余 0 次/)

  // 4th read hits readBudget (3) -> structured error, does NOT throw
  const r4 = await readTool.execute({ offset: 3 })
  assert.deepEqual(r4, {
    ok: false,
    error: '工具调用已达本轮软上限',
    code: 'TOOL_BUDGET_EXCEEDED',
    retryable: false,
    hint: '请直接基于已获取的信息总结并回复用户',
  })

  // Write tool still has totalBudget remaining (totalUsed=3 < 4, writeUsed=0 < 2)
  const w1 = await writeTool.execute({ name: 'a.md' })
  assert.equal(w1.saved, 'a.md')
  assert.match(w1._budgetNotice, /剩余 0 次/)

  // Next write hits totalBudget (4)
  const w2 = await writeTool.execute({ name: 'b.md' })
  assert.equal(w2.code, 'TOOL_BUDGET_EXCEEDED')
  assert.equal(registry.stats().budgetExceeded, true)
  assert.equal(traces.length, 4)
})

test('semantic doom_loop circuit breaker blocks 3rd consecutive canonical repeat', async () => {
  let executions = 0
  const registry = createToolRegistry()
  const tool = registry.wrap({
    name: 'read_chapter',
    description: 'read',
    parameters: { type: 'object', properties: {} },
    read: async args => {
      executions++
      return { ok: true, args }
    },
    label: () => '查阅',
  })

  assert.equal(canonicalizeArgs({ b: 2, a: { y: 1, x: 0 } }), canonicalizeArgs({ a: { x: 0, y: 1 }, b: 2 }))

  const c1 = await tool.execute({ chapter: 1, offset: 0 })
  const c2 = await tool.execute({ offset: 0, chapter: 1 })
  const c3 = await tool.execute({ chapter: 1, offset: 0 })
  assert.equal(c1.ok, true)
  assert.equal(c2.ok, true)
  assert.equal(c3.ok, false)
  assert.equal(c3.code, 'DOOM_LOOP_DETECTED')
  assert.equal(executions, 2)

  // Different argument resets consecutive streak
  const c4 = await tool.execute({ chapter: 1, offset: 4096 })
  assert.equal(c4.ok, true)
  assert.equal(executions, 3)
})

test('truncateToolOutput preserves head and tail with omission notice and surrogate safety', () => {
  const short = '短内容'
  assert.equal(truncateToolOutput(short, 16384), short)

  const big = '头'.repeat(5000) + '🌊'.repeat(6000) + '尾'.repeat(5000)
  const pruned = truncateToolOutput(big, 16384)
  assert.ok(pruned.length <= 16450)
  assert.ok(pruned.startsWith('头'.repeat(100)))
  assert.ok(pruned.endsWith('尾'.repeat(100)))
  assert.match(pruned, /\[\.\.\. 已省略 \d+ 字符，如需详情请分页读取 \.\.\.\]/)
  // Verify no unpaired surrogates
  for (let i = 0; i < pruned.length; i++) {
    const code = pruned.charCodeAt(i)
    if (code >= 0xD800 && code <= 0xDBFF) {
      const next = pruned.charCodeAt(i + 1)
      assert.ok(next >= 0xDC00 && next <= 0xDFFF, `Unpaired high surrogate at ${i}`)
      i++
    } else {
      assert.ok(!(code >= 0xDC00 && code <= 0xDFFF), `Unpaired low surrogate at ${i}`)
    }
  }
})

test('normalizeToolError converts runtime failures to structured object while abort still rethrows', async () => {
  const normalized = normalizeToolError(new Error('文件不存在'))
  assert.equal(normalized.ok, false)
  assert.equal(normalized.code, 'TOOL_EXECUTION_ERROR')
  assert.equal(normalized.error, '文件不存在')

  const controller = new AbortController()
  const registry = createToolRegistry({ signal: controller.signal })
  const failing = registry.wrap({
    name: 'read_notes',
    description: 'notes',
    parameters: { type: 'object', properties: {} },
    read: async () => { throw new Error('模拟失败') },
    label: () => '查阅设定',
  })
  const res = await failing.execute({})
  assert.equal(res.ok, false)
  assert.equal(res.code, 'TOOL_EXECUTION_ERROR')
  assert.equal(res.error, '模拟失败')

  controller.abort(new Error('cancelled'))
  await assert.rejects(() => failing.execute({}))
})

test('write tools execute serially under mutex while read tools run in parallel', async () => {
  const delay = ms => new Promise(r => setTimeout(r, ms))
  const lock = createWriteLock()
  let activeWrites = 0
  let maxActiveWrites = 0
  const writeOrder = []

  const registry = createToolRegistry()
  const writeTool = registry.wrap({
    name: 'mcp_write_book',
    description: 'write',
    parameters: { type: 'object', properties: {} },
    read: async ({ id }) => {
      activeWrites++
      maxActiveWrites = Math.max(maxActiveWrites, activeWrites)
      writeOrder.push(`start-${id}`)
      await delay(25)
      writeOrder.push(`end-${id}`)
      activeWrites--
      return { id }
    },
    label: () => '修改',
  })

  let activeReads = 0
  let maxActiveReads = 0
  const readTool = registry.wrap({
    name: 'read_chapter',
    description: 'read',
    parameters: { type: 'object', properties: {} },
    read: async ({ id }) => {
      activeReads++
      maxActiveReads = Math.max(maxActiveReads, activeReads)
      await delay(25)
      activeReads--
      return { id }
    },
    label: () => '查阅',
  })

  await Promise.all([
    writeTool.execute({ id: 1 }),
    writeTool.execute({ id: 2 }),
    writeTool.execute({ id: 3 }),
  ])
  assert.equal(maxActiveWrites, 1)
  assert.deepEqual(writeOrder, ['start-1', 'end-1', 'start-2', 'end-2', 'start-3', 'end-3'])

  await Promise.all([
    readTool.execute({ id: 1 }),
    readTool.execute({ id: 2 }),
    readTool.execute({ id: 3 }),
  ])
  assert.ok(maxActiveReads >= 2, `Expected parallel reads, got maxActiveReads=${maxActiveReads}`)

  // Direct lock abort check
  const ac = new AbortController()
  ac.abort(new Error('stop'))
  assert.throws(() => lock.run(async () => {}, ac.signal))
})

test('bridge assets, cordis.patch.yml, openai.mjs, and Harness.kt profileFiles stay in sync', () => {
  const actualBridgeFiles = readdirSync(bridgeDir).sort()
  const harnessSrc = readFileSync(harnessFile, 'utf8')
  const match = harnessSrc.match(/private val profileFiles = listOf\(([^)]+)\)/)
  assert.ok(match, 'profileFiles declaration not found in Harness.kt')
  const declaredFiles = [...match[1].matchAll(/"([^"]+)"/g)].map(m => m[1]).sort()
  assert.deepEqual(declaredFiles, actualBridgeFiles)

  const patchYml = readFileSync(resolve(bridgeDir, 'cordis.patch.yml'), 'utf8')
  assert.match(patchYml, /maxParallelToolCalls:\s*4/)

  const openaiSrc = readFileSync(resolve(bridgeDir, 'openai.mjs'), 'utf8')
  assert.match(openaiSrc, /DEFAULT_MAX_ROUNDS\s*=\s*28/)
  assert.match(openaiSrc, /DEFAULT_MAX_ARGUMENTS_LENGTH\s*=\s*131072/)

  const agentSrc = readFileSync(resolve(bridgeDir, 'agent.mjs'), 'utf8')
  assert.match(agentSrc, /createToolRegistry/)
  assert.ok(!agentSrc.includes('budget < 0'), 'agent.mjs must not fail turn solely on soft budget exhaustion')
})

test('openai.mjs allows 28 rounds and 128K tool arguments by default and supports overrides', async () => {
  const hook = registerHooks({
    resolve(specifier, context, nextResolve) {
      if (specifier === '@deepseek-ai/dsh-llm') return { shortCircuit: true, url: 'stub://dsh-llm' }
      if (specifier === '@deepseek-ai/dsh-llm/message') return { shortCircuit: true, url: 'stub://dsh-llm-message' }
      return nextResolve(specifier, context)
    },
    load(url, context, nextLoad) {
      if (url === 'stub://dsh-llm') {
        return { shortCircuit: true, format: 'module', source: 'export const isAgentLoopRequest = req => Boolean(req?.loop)' }
      }
      if (url === 'stub://dsh-llm-message') {
        return { shortCircuit: true, format: 'module', source: 'export const extractTextContent = c => typeof c === "string" ? c : c.filter(b => b.type === "text").map(b => b.text).join("")' }
      }
      return nextLoad(url, context)
    },
  })
  try {
    const { openAI } = await import('../app/src/main/assets/bridge/openai.mjs')
    const longArg = JSON.stringify({ text: '字'.repeat(100000) })
    assert.ok(longArg.length > 100000 && longArg.length <= 131072)

    const adapter = openAI(async () => ({
      choices: [{
        finish_reason: 'tool_calls',
        message: {
          role: 'assistant',
          content: '',
          tool_calls: [{ id: 'c1', type: 'function', function: { name: 'mcp_write_book', arguments: longArg } }],
        },
      }],
    }))

    // 28 rounds succeed with 100K+ argument payload
    for (let i = 0; i < 28; i++) {
      const chunks = []
      for await (const chunk of adapter.stream({ loop: true, model: 'test', messages: [{ role: 'user', content: 'hi' }], tools: [] })) {
        chunks.push(chunk)
      }
      assert.equal(chunks.find(c => c.type === 'tool-call-delta')?.argumentsDelta.length, longArg.length)
    }

    // 29th round exceeds default 28-round cap
    await assert.rejects(async () => {
      for await (const _ of adapter.stream({ loop: true, model: 'test', messages: [{ role: 'user', content: 'hi' }], tools: [] })) {}
    }, /请求已达 28 轮上限/)

    // Arguments exceeding 131072 still rejected
    const oversizeAdapter = openAI(async () => ({
      choices: [{
        finish_reason: 'tool_calls',
        message: {
          role: 'assistant',
          content: '',
          tool_calls: [{ id: 'c2', type: 'function', function: { name: 'mcp_write_book', arguments: 'a'.repeat(131073) } }],
        },
      }],
    }))
    await assert.rejects(async () => {
      for await (const _ of oversizeAdapter.stream({ loop: true, model: 'test', messages: [{ role: 'user', content: 'hi' }], tools: [] })) {}
    }, /模型返回的工具调用无效/)

    // Custom options override maxRounds
    const customAdapter = openAI(async () => ({
      choices: [{ finish_reason: 'stop', message: { role: 'assistant', content: 'done' } }],
    }), { maxRounds: 2 })
    for (let i = 0; i < 2; i++) {
      for await (const _ of customAdapter.stream({ loop: true, model: 'test', messages: [{ role: 'user', content: 'hi' }], tools: [] })) {}
    }
    await assert.rejects(async () => {
      for await (const _ of customAdapter.stream({ loop: true, model: 'test', messages: [{ role: 'user', content: 'hi' }], tools: [] })) {}
    }, /请求已达 2 轮上限/)
  } finally {
    hook.deregister()
  }
})
