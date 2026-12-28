type Value = { raw: string; display?: string; value?: number; literalBool?: boolean }
const states = new Set(
  'PARK DRIVE ON OFF OPEN CLOSED CHARGING IDLE READY STANDBY MOVING STOPPED LOCKED UNLOCKED PLAYING PAUSED MUTED ACTIVE OK LOW MED HIGH FAULT LO HI AUTO'.split(
    ' ',
  ),
)
const epsilon = 1e-6

const numeric = ({ raw, value }: Value) => value ?? (raw.trim() ? Number(raw) : NaN)
function truth(v: Value) {
  const n = numeric(v)
  return Number.isFinite(n)
    ? Math.abs(n) > epsilon
    : !/^(?:|false|off|no|--|none|idle|stopped|closed|all closed|paused|standby|released|unlocked)$/i.test(
        v.raw.trim(),
      )
}

function compare(a: Value, op: string, b: Value) {
  const delta = numeric(a) - numeric(b)
  switch (op) {
    case '<':
      return delta < -epsilon
    case '<=':
      return delta <= epsilon
    case '>':
      return delta > epsilon
    case '>=':
      return delta >= -epsilon
  }
  const eq =
    a.literalBool || b.literalBool
      ? truth(a) === truth(b)
      : Number.isFinite(delta)
        ? Math.abs(delta) <= epsilon
        : [a.raw, a.display].some(
            (x) => x !== undefined && [b.raw, b.display].some((y) => x.toLowerCase() === y?.toLowerCase()),
          )
  return op === '==' ? eq : !eq
}

export function visible(expr: string | undefined, resolve: (key: string) => Value | undefined) {
  if (!expr?.trim()) return true
  const tokens =
    expr
      .match(
        /\s+|[a-zA-Z_][\w.]*|-?(?:\d+\.?\d*|\.\d+)|"(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*'|&&|\|\||!=|==|<=|>=|./gs,
      )
      ?.filter((t) => t.trim()) ?? []
  let i = 0
  function take(pattern: RegExp) {
    if (i < tokens.length && pattern.test(tokens[i])) return tokens[i++]
  }
  function operand(rhs = false): Value {
    const word = tokens[i++]
    if (!word) throw new Error('Missing operand')
    if (/^(true|false)$/i.test(word)) return { raw: word, literalBool: true }
    if (/^(['"]).*\1$/s.test(word)) return { raw: word.slice(1, -1).replace(/\\(.)/g, '$1') }
    if (states.has(word) || Number.isFinite(Number(word))) return { raw: word }
    if (!/^[a-zA-Z_]/.test(word) || /^(and|or|not)$/i.test(word)) throw new Error('Invalid operand')
    return (
      resolve(word) ?? {
        raw:
          !/^(charging|moving)$/i.test(word) &&
          (states.has(word.toUpperCase()) || (rhs && !word.includes('.')))
            ? word
            : '',
      }
    )
  }
  function unary(): boolean {
    if (take(/^(!|not)$/i)) return !unary()
    if (take(/^\($/)) {
      const result = or()
      if (!take(/^\)$/)) throw new Error('Expected )')
      return result
    }
    const a = operand(),
      op = take(/^(==|!=|>=?|<=?)$/)
    return op ? compare(a, op, operand(op === '==' || op === '!=')) : truth(a)
  }
  function and() {
    let value = unary()
    while (take(/^(&&|and)$/i)) value = unary() && value
    return value
  }
  function or() {
    let value = and()
    while (take(/^(\|\||or)$/i)) value = and() || value
    return value
  }
  try {
    return or() || i !== tokens.length
  } catch {
    return true
  }
}
