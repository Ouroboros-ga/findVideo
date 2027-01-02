// Node 24.22.3: node runtime/test_turn.mjs <directory containing the locked node_modules>
// In-process DSH scheduler and writing bridge. No Web host, credentials or model network.
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { registerHooks } from 'node:module'
import { resolve } from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'
import { pathToFileURL } from 'node:url'

const root = resolve(process.argv[2] ?? '.')
const parentURL = pathToFileURL(resolve(root, 'package.json')).href
const bridge = new URL('../app/src/main/assets/bridge/', import.meta.url)
const source = name => readFileSync(new URL(name, bridge), 'utf8')
assert.equal(JSON.parse(readFileSync(resolve(root, 'node_modules/@deepseek-ai/dsh/package.json'))).version, '0.4.0-rc.2')
registerHooks({
  resolve(name, context, next) {
    if (name.startsWith('@deepseek-ai/') || name === 'ws') return next(name, { ...context, parentURL })
    return next(name, context)
  },
  load(url, context, next) {
    if (url === new URL('agent.mjs', bridge).href)
      return { shortCircuit: true, format: 'module', source: source('agent.mjs') + '\nexport {run}' }
    return next(url, context)
  },
})

const { Context } = await import('@deepseek-ai/cordis')
const { run } = await import(new URL('agent.mjs', bridge))
const ctx = new Context()
const config = {
  'system-prompt': { includeHarnessIdentity: false, includeRuntimeContext: false, personaPrefix: '' },
  'agent-loop': { maxParallelToolCalls: Number(source('cordis.patch.yml').match(/maxParallelToolCalls: (\d+)/)[1]) },
}
const plugins = []
for (const name of ['llm', 'session-projection', 'session-store', 'session-data-persisted',
  'system-prompt', 'tools', 'tool-registry-native', 'agent', 'agent-loop']) {
  const m = await import('@deepseek-ai/dsh-' + name)
  plugins.push(ctx.plugin(m.default ?? m, config[name] ?? {}))
}
for (let i = 0; i < 100 && plugins.some(p => p.state !== 2); i++) await delay(10)
assert(plugins.every(p => p.state === 2))

// Yield inside the real registrations so overlapping execution is directly observable.
let active = 0, activeWrites = 0, peak = 0, overlaps = 0
const original = ctx.tools.register
const executed = []
ctx.tools.register = function (entry, ...args) {
  const { execute } = entry
  return original.call(this, { ...entry, async execute(...values) {
    executed.push(entry.name)
    peak = Math.max(peak, ++active)
    const writing = entry.name !== 'read_notes'
    if (writing) activeWrites++
    if (active > 1 && activeWrites) overlaps++
    try { await delay(8); return await execute.apply(this, values) } finally {
      if (writing) activeWrites--
      active--
    }
  } }, ...args)
}
let id = 0
const call = (name, args) => ({ id: 'test' + ++id, type: 'function', function: { name, arguments: JSON.stringify(args) } })
const reads = (count, start = 0) => Array.from({length: count}, (_, i) => call('read_notes', { offset: start + i }))
const writes = count => Array.from({length: count}, (_, i) => call('mcp_write_book', { text: String(i) }))
const final = { content: '完成' }
async function turn(model) {
  const requests = [], files = [], changes = []
  executed.length = 0
  let error
  try {
    const answer = await run(ctx, {
      model: 'fixture', prompt: 'current', history: [{role: 'user', content: 'old'}, {role: 'assistant', content: 'answer'}],
      chapters: [], currentIndex: -1, notes: 'x'.repeat(64),
      remote: [{name: 'mcp_write_book', description: 'mock', parameters: {type: 'object', properties: {text: {type:'string'}}}}],
    }, {
      signal: new AbortController().signal,
      emit(type, data) { if (type === 'file') files.push(JSON.parse(data)) },
      exchange(type, raw) {
        const body = JSON.parse(raw)
        if (type === 'mcp') { changes.push(body.args.text); return {result:'ok'} }
        requests.push(body)
        const message = model(requests.length)
        return { choices: [{ message, finish_reason: message.tool_calls ? 'tool_calls' : 'stop' }] }
      },
    })
    assert.equal(answer, '完成')
  } catch (e) { error = e }
  for (const body of requests)
    assert.deepEqual(body.messages.filter(m => m.role === 'user').map(m => m.content), ['old', 'current'])
  return { requests, files, changes, error }
}

const file = () => call('write_file', {name:'draft.txt',text:'稿件'})
let result = await turn(n => n === 1 ? {tool_calls: [...reads(5), ...writes(2), file()]} :
  n < 16 ? {tool_calls: reads(1,n)} : final)
assert.ifError(result.error)
assert.equal(peak, 4)
assert.equal(overlaps, 0)
assert.deepEqual(result.changes, ['0','1'])
assert.equal(result.requests.length, 16)
assert(result.requests[14].messages.some(m => m.content?.includes('收尾')))
assert(!result.requests[15].tools)
assert.equal(result.files[0].text, '稿件')

result = await turn(n => n === 1 ? {tool_calls: reads(16)} : n === 2 ? {tool_calls: reads(16,16)} : final)
assert.ifError(result.error)
assert.equal(executed.length, 32)
assert(!result.requests[2].tools)

result = await turn(n => n === 1 ? {tool_calls: writes(15)} : n === 2 ? {tool_calls: writes(2)} : final)
assert.ifError(result.error)
assert.equal(result.changes.length, 15)
assert(!result.requests[2].tools)
assert(result.requests[2].messages.some(m => m.content?.includes('整批未执行')))

result = await turn(n => n === 1 ? {tool_calls:[file()]} : n <= 4 ? {tool_calls: reads(1)} : final)
assert.ifError(result.error)
assert.equal(executed.length, 3)
assert(!result.requests[4].tools)
assert.equal(result.files.length, 1)

const append = () => call('write_file', {name:'draft.txt',text:'尾',append:true})
result = await turn(n => n === 1 ? {tool_calls:[file()]} : n < 4 ? {tool_calls:[append()]} : final)
assert.ifError(result.error)
assert.equal(result.files[0].text, '稿件尾')
assert(!result.requests[3].tools)

result = await turn(n => n === 1 ? {tool_calls:[file(), ...writes(1)]} : {tool_calls: reads(1,n)})
assert(result.error)
assert.equal(result.requests.length, 16)
assert.equal(result.files.length, 0)
assert.equal(result.changes.length, 1)
console.log('PASS: DSH peak 4, serialized changes, 16 requests, 32 tools, whole-batch refusal, repeats, delivery and failure')
