import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { createRequire } from 'node:module'

const executablePath = process.env.STUDIO_EXECUTABLE
const cliExecutable: string = executablePath || createRequire(import.meta.url)('electron')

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
    return JSON.parse(expectedStatus ? result.stderr : result.stdout)
  }
}
