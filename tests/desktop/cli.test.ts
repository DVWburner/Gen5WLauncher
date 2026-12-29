import assert from 'node:assert/strict'
import { test } from 'node:test'
import { parseCliError } from './cli.ts'

const diagnostic =
  '[22559:1229/071527.328351:ERROR:ui/gl/gl_display.cc:648] Initialization of all (1) EGL display types failed.'
const conflict = { error: 'This theme changed in another window.', status: 409 }
const json = JSON.stringify(conflict)

test('a CLI conflict survives Electron diagnostics on stderr', () => {
  assert.deepEqual(parseCliError(json + '\n'), conflict)
  assert.deepEqual(parseCliError([json, diagnostic].join('\n')), conflict)
  assert.deepEqual(parseCliError([diagnostic, json, diagnostic].join('\r\n')), conflict)
})

test('CLI stderr still requires one error response and rejects unexpected output', () => {
  for (const input of [
    diagnostic,
    '{',
    '{}',
    json + '\n' + json,
    'unexpected\n' + json,
    json + '\n[ERROR] invalid',
  ]) {
    assert.throws(() => parseCliError(input))
  }
})
