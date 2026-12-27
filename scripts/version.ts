import { readFileSync, realpathSync, renameSync, writeFileSync } from 'node:fs'

function replaceOne(text: string, pattern: RegExp, value: string) {
  if (text.match(pattern)?.length !== 1) throw new Error(`Expected exactly one match for ${pattern}`)
  return text.replace(pattern, (_, prefix, suffix) => prefix + value + suffix)
}

export function launcherVersion(mode: 'check' | 'sync' = 'check'): string {
  const { version, androidVersionCode } = JSON.parse(readFileSync('package.json', 'utf8'))
  if (typeof version !== 'string' || !/^(0|[1-9]\d*)(\.(0|[1-9]\d*)){2}$/.test(version))
    throw new Error('package.json version must be X.Y.Z')
  if (!Number.isInteger(androidVersionCode) || androidVersionCode < 1 || androidVersionCode > 2_100_000_000)
    throw new Error('package.json androidVersionCode must be an integer from 1 to 2100000000')

  const ref = process.env.GITHUB_REF
  if (mode === 'check' && ref?.startsWith('refs/tags/v') && ref !== 'refs/tags/v' + version)
    throw new Error(`Tag ${ref} does not match package.json version v${version}`)

  const changes = new Map<string, string>()
  function update(path: string, render: (text: string) => string) {
    const original = readFileSync(path, 'utf8')
    const expected = render(original)
    if (expected !== original) changes.set(path, expected)
  }

  const code = String(androidVersionCode)
  update('android/app/AndroidManifest.xml', (text) => {
    const manifest = replaceOne(text, /(android:versionName\s*=\s*")[^"]*(")/g, version)
    return replaceOne(manifest, /(android:versionCode\s*=\s*")[^"]*(")/g, code)
  })
  update('android/service/java/com/gen5w/launcher/svc/HomeSwitcher.java', (text) =>
    replaceOne(text, /(\bEXPECTED_APP_VERSION_CODE\s*=\s*)\d+(\s*;)/g, code),
  )
  update('package-lock.json', (text) => {
    const lock = JSON.parse(text)
    const root = lock.packages['']
    if (lock.version === version && root.version === version) return text
    lock.version = root.version = version
    const result = JSON.stringify(lock, null, 2) + '\n'
    return text.includes('\r\n') ? result.replaceAll('\n', '\r\n') : result
  })

  if (mode === 'check' && changes.size)
    throw new Error(`Stale versions in ${[...changes.keys()].join(', ')}. Run npm run version:sync.`)
  for (const [path, text] of changes) {
    const temp = path + '.tmp-' + process.pid
    writeFileSync(temp, text)
    renameSync(temp, path)
  }
  return version
}

if (process.argv[1] && realpathSync(process.argv[1]) === import.meta.filename) {
  const mode = process.argv[2]
  if (mode !== 'check' && mode !== 'sync') throw new Error('Expected check or sync')
  console.log('Launcher and Studio v' + launcherVersion(mode))
}
