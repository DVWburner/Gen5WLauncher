import { existsSync } from 'node:fs'
import { homedir } from 'node:os'
import { isAbsolute, join } from 'node:path'

export function previewSdk(checkout?: string, env = process.env) {
  const configured = env.ANDROID_HOME || env.ANDROID_SDK_ROOT
  if (configured && !isAbsolute(configured))
    throw Error('Set ANDROID_HOME to the absolute Android SDK directory.')
  const local = checkout && join(checkout, '.build-tools/android-sdk')
  const home = homedir()
  const standard =
    process.platform === 'darwin'
      ? join(home, 'Library/Android/sdk')
      : process.platform === 'win32'
        ? join(
            env.LOCALAPPDATA && isAbsolute(env.LOCALAPPDATA) ? env.LOCALAPPDATA : join(home, 'AppData/Local'),
            'Android/Sdk',
          )
        : join(home, 'Android/Sdk')
  const sdk = configured || (local && existsSync(local) ? local : standard)
  const exe = process.platform === 'win32' ? '.exe' : ''
  return {
    sdk,
    adb: join(sdk, 'platform-tools', 'adb' + exe),
    emulator: join(sdk, 'emulator', 'emulator' + exe),
  }
}
