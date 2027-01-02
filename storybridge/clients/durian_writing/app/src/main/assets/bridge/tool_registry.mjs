// Extensible tool registry and governance middleware for the DSH writing bridge.
// Handles tiered read/write budgets with soft convergence, semantic doom-loop
// breaking, head+tail large output pruning, unified error normalization, and
// write-tool serial mutual exclusion under parallel tool execution.

export const DEFAULT_TOOL_LIMITS = Object.freeze({
  readBudget: 48,
  writeBudget: 20,
  totalBudget: 60,
  softWarnRemaining: 2,
  doomLoopThreshold: 3,
  maxOutputChars: 16384,
})

const READ_ONLY_TOOLS = new Set([
  'list_chapters',
  'read_chapter',
  'read_notes',
  'search_book',
  'list_files',
  'read_file',
  'skill',
  'mcp_read_book',
  'mcp_app_state',
  'mcp_get_preferences',
  'mcp_list_books',
  'mcp_word_repetition',
  'mcp_character_index',
  'mcp_web_search',
  'mcp_read_web',
  'mcp_terminal',
])

const WRITE_TOOLS = new Set([
  'write_file',
  'edit_file',
  'mcp_write_book',
  'mcp_write_catalog',
  'mcp_write_profile',
  'mcp_write_material',
  'mcp_set_preferences',
  'mcp_trash_books',
  'mcp_restore_books',
  'mcp_add_skill',
  'mcp_install_apk',
  'mcp_subagent',
  'mcp_todo_write',
])

function positiveInt(value, fallback) {
  return Number.isSafeInteger(value) && value > 0 ? value : fallback
}

function nonNegativeInt(value, fallback) {
  return Number.isSafeInteger(value) && value >= 0 ? value : fallback
}

export function resolveToolLimits(overrides = {}) {
  const src = overrides && typeof overrides === 'object' ? overrides : {}
  return {
    readBudget: positiveInt(src.readBudget, DEFAULT_TOOL_LIMITS.readBudget),
    writeBudget: positiveInt(src.writeBudget, DEFAULT_TOOL_LIMITS.writeBudget),
    totalBudget: positiveInt(src.totalBudget, DEFAULT_TOOL_LIMITS.totalBudget),
    softWarnRemaining: nonNegativeInt(src.softWarnRemaining, DEFAULT_TOOL_LIMITS.softWarnRemaining),
    doomLoopThreshold: positiveInt(src.doomLoopThreshold, DEFAULT_TOOL_LIMITS.doomLoopThreshold),
    maxOutputChars: positiveInt(src.maxOutputChars, DEFAULT_TOOL_LIMITS.maxOutputChars),
  }
}

export function classifyTool(name, entry = null) {
  if (entry?.category === 'read' || entry?.readOnly === true) return 'read'
  if (entry?.category === 'write' || entry?.readOnly === false) return 'write'
  if (READ_ONLY_TOOLS.has(name)) return 'read'
  if (WRITE_TOOLS.has(name)) return 'write'
  // Unknown external MCP tools default to write/side-effect for safety.
  return 'write'
}

function canonicalValue(value) {
  if (value === null || typeof value !== 'object') return value
  if (Array.isArray(value)) return value.map(canonicalValue)
  const sorted = {}
  for (const key of Object.keys(value).sort()) {
    const child = value[key]
    if (child !== undefined) sorted[key] = canonicalValue(child)
  }
  return sorted
}

export function canonicalizeArgs(args) {
  try {
    return JSON.stringify(canonicalValue(args ?? {}))
  } catch {
    return String(args)
  }
}

function safeBoundary(text, pos) {
  return pos > 0 && pos < text.length && /[\uDC00-\uDFFF]/.test(text[pos]) ? pos - 1 : pos
}

function safeTailStart(text, pos) {
  return pos > 0 && pos < text.length && /[\uDC00-\uDFFF]/.test(text[pos]) ? pos + 1 : pos
}

export function truncateToolOutput(text, maxChars = DEFAULT_TOOL_LIMITS.maxOutputChars) {
  const raw = typeof text === 'string' ? text : JSON.stringify(text)
  if (!raw || raw.length <= maxChars) return raw ?? ''
  if (maxChars < 80) return raw.slice(0, safeBoundary(raw, maxChars))
  const markerEstimate = 48
  const budget = Math.max(32, maxChars - markerEstimate)
  const headBudget = Math.floor(budget * 0.65)
  const tailBudget = budget - headBudget
  const headEnd = safeBoundary(raw, headBudget)
  const tailStart = safeTailStart(raw, raw.length - tailBudget)
  if (headEnd >= tailStart) return raw
  const omitted = tailStart - headEnd
  return `${raw.slice(0, headEnd)}\n[... 已省略 ${omitted} 字符，如需详情请分页读取 ...]\n${raw.slice(tailStart)}`
}

export function normalizeToolError(error) {
  const raw = typeof error === 'string' ? error : error?.message ? String(error.message) : '工具执行失败'
  const message = raw.replace(/\s+/g, ' ').trim().slice(0, 500) || '工具执行失败'
  return {
    ok: false,
    error: message,
    code: 'TOOL_EXECUTION_ERROR',
    retryable: false,
    hint: '请根据错误原因调整参数或改用其他工具，不要重复相同调用',
  }
}

export function createWriteLock() {
  let tail = Promise.resolve()
  return {
    run(fn, signal) {
      signal?.throwIfAborted?.()
      const next = tail.then(async () => {
        signal?.throwIfAborted?.()
        return await fn()
      })
      tail = next.catch(() => {})
      return next
    },
  }
}

function attachBudgetNotice(value, remaining) {
  const notice =
    remaining <= 0
      ? '本轮工具调用即将达到软上限（剩余 0 次），请直接基于已有信息汇总并回复用户。'
      : `本轮工具调用预算即将耗尽（剩余 ${remaining} 次），请尽快汇总已有信息并完成回复。`
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    return { ...value, _budgetNotice: notice }
  }
  return { data: value, _budgetNotice: notice }
}

export function createToolRegistry({ limits, signal, emit } = {}) {
  const cfg = resolveToolLimits(limits)
  const entries = new Map()
  const writeLock = createWriteLock()

  let readUsed = 0
  let writeUsed = 0
  let totalUsed = 0
  let budgetExceeded = false
  let lastSignature = null
  let consecutiveRepeats = 0

  function register(entry) {
    if (!entry?.name || typeof entry.read !== 'function') throw Error('Invalid tool entry')
    entries.set(entry.name, {
      ...entry,
      category: classifyTool(entry.name, entry),
    })
    return registry
  }

  function registerAll(list) {
    for (const entry of list) register(entry)
    return registry
  }

  function stats() {
    return {
      readUsed,
      writeUsed,
      totalUsed,
      readRemaining: Math.max(0, cfg.readBudget - readUsed),
      writeRemaining: Math.max(0, cfg.writeBudget - writeUsed),
      totalRemaining: Math.max(0, cfg.totalBudget - totalUsed),
      budgetExceeded,
      limits: { ...cfg },
    }
  }

  function wrap(entry) {
    const category = classifyTool(entry.name, entry)
    return {
      name: entry.name,
      description: entry.description,
      parameters: entry.parameters,
      output: {
        schema: { type: 'object' },
        render: (_, value) => [{ type: 'text', text: truncateToolOutput(value, cfg.maxOutputChars) }],
      },
      async execute(args) {
        signal?.throwIfAborted?.()

        const signature = `${entry.name}:${canonicalizeArgs(args)}`
        if (signature === lastSignature) consecutiveRepeats += 1
        else {
          lastSignature = signature
          consecutiveRepeats = 1
        }
        if (consecutiveRepeats >= cfg.doomLoopThreshold) {
          return {
            ok: false,
            error: '检测到连续重复调用相同工具与参数，已拦截',
            code: 'DOOM_LOOP_DETECTED',
            retryable: false,
            hint: '请调整参数、改用其他工具，或直接基于已获取的信息总结并回复用户',
          }
        }

        const categoryUsed = category === 'read' ? readUsed : writeUsed
        const categoryLimit = category === 'read' ? cfg.readBudget : cfg.writeBudget
        if (totalUsed >= cfg.totalBudget || categoryUsed >= categoryLimit) {
          budgetExceeded = true
          return {
            ok: false,
            error: '工具调用已达本轮软上限',
            code: 'TOOL_BUDGET_EXCEEDED',
            retryable: false,
            hint: '请直接基于已获取的信息总结并回复用户',
          }
        }

        totalUsed += 1
        if (category === 'read') readUsed += 1
        else writeUsed += 1

        const totalRem = cfg.totalBudget - totalUsed
        const categoryRem = categoryLimit - (category === 'read' ? readUsed : writeUsed)
        const remaining = Math.min(totalRem, categoryRem)

        let value
        try {
          const invoke = async () => {
            signal?.throwIfAborted?.()
            return await entry.read(args)
          }
          value = category === 'write' ? await writeLock.run(invoke, signal) : await invoke()
        } catch (error) {
          if (signal?.aborted) signal.throwIfAborted()
          return normalizeToolError(error)
        }

        signal?.throwIfAborted?.()
        if (typeof entry.label === 'function') emit?.('trace', entry.label(args))
        if (remaining <= cfg.softWarnRemaining) return attachBudgetNotice(value, remaining)
        return value
      },
    }
  }

  function attachToAgent(agent) {
    const localNames = new Set()
    for (const entry of entries.values()) {
      if (!entry.name.startsWith('mcp_')) localNames.add(entry.name)
      agent.ctx.tools.register(wrap(entry))
    }
    return localNames
  }

  const registry = {
    register,
    registerAll,
    list: () => [...entries.values()],
    stats,
    wrap,
    attachToAgent,
  }
  return registry
}
