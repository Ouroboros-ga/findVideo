import { extractTextContent } from '@deepseek-ai/dsh-llm/message'
import { isAgentLoopRequest } from '@deepseek-ai/dsh-llm'

const maxRounds = 16
const snapshotReads = new Set(['list_chapters', 'read_chapter', 'read_notes', 'search_book', 'skill'])

// 文件副本随写入变化，MCP 与插件的副作用未知，一律保留独占执行。
export const isSnapshotRead = name => snapshotReads.has(name)

function toWire(message) {
  const { role, content } = message
  const wire = { role, content: extractTextContent(content) }
  if (role === 'tool') wire.tool_call_id = message.toolCallId
  if (role === 'assistant') {
    const calls = content.filter(block => block.type === 'tool-call')
    if (calls.length) {
      wire.tool_calls = calls.map(block => ({
        id: block.id,
        type: 'function',
        function: { name: block.name, arguments: block.arguments },
      }))
      // 只有请求调用工具的回复才需要把推理内容带回给模型
      const reasoning = content.find(block => block.type === 'reasoning')
      if (reasoning) wire.reasoning_content = reasoning.text
    }
  }
  return wire
}

function nonempty(value) {
  return typeof value === 'string' && value.trim().length > 0
}

// 把模型的一次完整回复拆成智能体按顺序接收的消息片段
function* completionChunks(response) {
  if (response?.error) throw Error(response.error.message || '模型请求失败')
  const choice = response?.choices?.[0]
  const message = choice?.message
  if (!message || (message.role && message.role !== 'assistant')) throw Error('无效的模型响应')
  const calls = message.tool_calls ?? []
  if (!Array.isArray(calls) || calls.length > 16) throw Error('模型返回的工具调用数量或格式不正确')
  const reason = choice.finish_reason
  if (reason === 'length') {
    yield { type: 'finish', reason: { kind: 'max-tokens' } }
    return
  }
  if (reason && reason !== 'stop' && reason !== 'tool_calls') throw Error(`模型未正常完成：${reason}`)
  if (reason === 'tool_calls' && !calls.length) throw Error('模型返回的工具调用不完整')
  if (!calls.length && !nonempty(message.content)) throw Error('模型没有返回正文')
  let index = 0
  if (calls.length && typeof message.reasoning_content === 'string') {
    yield { type: 'reasoning-delta', index: index++, text: message.reasoning_content }
  }
  if (typeof message.content === 'string' && message.content.length) {
    yield { type: 'text-delta', index: index++, text: message.content }
  }
  const ids = new Set()
  for (const call of calls) {
    const fn = call?.function
    if (
      !nonempty(call?.id) ||
      ids.has(call.id) ||
      call.type !== 'function' ||
      !nonempty(fn?.name) ||
      typeof fn.arguments !== 'string' ||
      fn.arguments.length > 4096
    )
      throw Error('模型返回的工具调用无效')
    ids.add(call.id)
    yield { type: 'tool-call-delta', index: index++, id: call.id, name: fn.name, argumentsDelta: fn.arguments }
  }
  yield { type: 'finish', reason: { kind: calls.length ? 'tool-calls' : 'stop' } }
}

export function openAI(sendRequest) {
  let rounds = 0
  let remaining = 32
  let exclusive = 16
  const reads = new Map()
  let previousEdits = new Set()
  async function* stream(request) {
    if (!isAgentLoopRequest(request)) throw Error('拒绝非官方循环生成的请求')
    let skipped = ''
    for (;;) {
      if (++rounds > maxRounds) throw Error('请求已达轮次上限')
      const final = rounds === maxRounds || remaining === 0 || !!skipped
      const messages = request.messages.map(toWire)
      const body = { model: request.model, messages }
      if (final) {
        messages.unshift({ role: 'system', content: skipped +
          '本轮工具已关闭，请根据实际结果总结交付。未执行或失败的操作必须说明，不得声称已完成。' })
      } else {
        const schemas = request.tools.filter(t => exclusive || isSnapshotRead(t.name))
        body.tools = schemas.map(schema => ({ type: 'function', function: schema }))
        if (rounds >= maxRounds - 1 || remaining <= 4 || exclusive <= 2)
          messages.unshift({ role: 'system', content:
            `请收尾，最多还可用工具 ${remaining} 次，其中非快照工具 ${exclusive} 次，剩余工具轮次 ${maxRounds - rounds}。请留出总结。` })
      }
      const response = await sendRequest(body)
      // 先校验整批，再让 DSH 看见任何调用，避免一批写入只执行前半段。
      const chunks = [...completionChunks(response)]
      const calls = chunks.filter(c => c.type === 'tool-call-delta')
      if (final && calls.length) throw Error('总结轮禁止工具调用')
      const exclusiveCount = calls.filter(c => !isSnapshotRead(c.name)).length
      if (calls.length > remaining || exclusiveCount > exclusive) {
        skipped = '上一批工具超出预算，整批未执行。'
        continue
      }
      // 文件追加和替换不能重放。正文、素材等由 Android 按实时书稿校验和去重。
      const edits = calls.filter(c => c.name === 'edit_file' || c.name === 'write_file')
        .map(c => JSON.stringify([c.name, c.argumentsDelta]))
      if (new Set(edits).size !== edits.length || edits.some(key => previousEdits.has(key))) {
        skipped = '检测到重复的文件修改，整批未执行，请核对之前的工具结果。'
        continue
      }
      previousEdits = new Set(edits)
      // 只中止完全相同的纯快照读取循环，不合并作者的重复提问。
      if (calls.length && !exclusiveCount) {
        const key = JSON.stringify(calls.map(c => [c.name, c.argumentsDelta]))
        const seen = reads.get(key) ?? 0
        if (seen >= 2) {
          skipped = '同一批资料已重复查阅，本批未执行。'
          continue
        }
        reads.set(key, seen + 1)
      }
      remaining -= calls.length
      exclusive -= exclusiveCount
      yield* chunks
      return
    }
  }
  return { stream }
}
