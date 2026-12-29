import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { createRequire } from 'node:module'

const executablePath = process.env.STUDIO_EXECUTABLE
const cliExecutable: string = executablePath || createRequire(import.meta.url)('electron')

export function parseCliError(stderr: string) {
  const diagnostic = /^\[\d+(?::\d+)?:\d{4}\/\d{6}\.\d+:(?:ERROR|WARNING):[\w./-]+:\d+\] .*$/gm
  const response = JSON.parse(stderr.replace(diagnostic, ''))
  assert.equal(typeof response?.error, 'string', stderr)
  return response
}

export function studioCli(profile: string) {
  return function cli(args: string[], input = '', expectedStatus = 0) {
    const result = spawnSync(
      cliExecutable,
      [
        ...(executablePath ? [] : ['.']),
        ...(process.platform === 'linux' && process.env.CI === 'true' ? ['--no-sandbox'] : []),
        '--user-data-dir=' + profile,
        '--studio-cli',
        ...args,
      ],
      { input, encoding: 'utf8', timeout: 20000 },
    )
    assert.equal(result.status, expectedStatus, String(result.error ?? result.stderr))
    return expectedStatus ? parseCliError(result.stderr) : JSON.parse(result.stdout)
  }
}
