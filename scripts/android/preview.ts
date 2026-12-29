import { execFile, spawn } from 'node:child_process'
import { once } from 'node:events'
import { setTimeout as delay } from 'node:timers/promises'
import { join } from 'node:path'
import { existsSync } from 'node:fs'
import { promisify } from 'node:util'
import { app as electron } from 'electron'
import { previewSdk } from './preview-sdk.ts'
import { emulatorSerial, previewSession, type PreviewDevice } from './preview-session.ts'

const app = 'com.gen5w.preview'
const execute = promisify(execFile)

async function launch(signal: AbortSignal): Promise<PreviewDevice> {
  const checkout = electron.isPackaged ? undefined : electron.getAppPath()
  const { sdk, adb, emulator } = previewSdk(checkout)
  if (!existsSync(adb))
    throw Error('Install Android SDK Platform Tools and set ANDROID_HOME (checked ' + adb + ').')

  function command(args: string[], input?: Buffer) {
    const result = execute(adb, args, { signal, timeout: 120_000, windowsHide: true })
    return new Promise<string>((resolve, reject) => {
      result.child.stdin!.on('error', reject).end(input)
      result.then(({ stdout }) => resolve(stdout.trim()), reject)
    })
  }

  async function selectEmulator(requested?: string) {
    const devices = await command(['devices'])
    if (requested || /^emulator-\d+\s/m.test(devices)) return emulatorSerial(devices, requested)
    const env: NodeJS.ProcessEnv = { ...process.env, ANDROID_HOME: sdk }
    const avds = checkout && join(checkout, '.build-tools/avd')
    if (avds && !env.ANDROID_AVD_HOME && existsSync(join(avds, 'Gen5W.ini'))) env.ANDROID_AVD_HOME = avds
    if (
      !existsSync(emulator) ||
      !/^Gen5W\r?$/m.test((await execute(emulator, ['-list-avds'], { env, signal })).stdout)
    )
      throw Error(
        'Start an Android 9+ emulator, or create a virtual device named Gen5W for automatic startup.',
      )

    const child = spawn(emulator, ['-avd', 'Gen5W', '-noaudio'], { env, detached: true, stdio: 'ignore' })
    await once(child, 'spawn')
    child.unref()
    const deadline = Date.now() + 180_000
    while (Date.now() < deadline) {
      await delay(1000, undefined, { signal })
      const list = await command(['devices'])
      if (!/^emulator-\d+\s+device\b/m.test(list)) continue
      const serial = emulatorSerial(list)
      if (
        (await command(['-s', serial, 'shell', 'getprop', 'sys.boot_completed'])) === '1' &&
        (await command(['-s', serial, 'emu', 'avd', 'name'])).split(/\r?\n/)[0] === 'Gen5W'
      )
        return serial
    }
    throw Error('Gen5W did not finish booting. Start the emulator in Android Studio and retry.')
  }

  const flag = process.argv.indexOf('--android-preview')
  const requested = flag < 0 ? undefined : process.argv[flag + 1]
  const apk = electron.isPackaged
    ? join(process.resourcesPath, 'Gen5WPreview.apk')
    : await (await import('./build-preview.ts')).buildPreview(signal)
  if (!existsSync(apk)) throw Error('The Android preview APK is missing. Reinstall Studio and retry.')
  const serial = await selectEmulator(requested ?? process.env.ANDROID_SERIAL)
  const device = (...args: string[]) => command(['-s', serial, ...args])
  if (
    (await device('shell', 'getprop', 'ro.kernel.qemu')) !== '1' &&
    (await device('shell', 'getprop', 'ro.boot.qemu')) !== '1'
  )
    throw Error('Refusing to install on an unverified emulator: ' + serial)
  if ((await device('shell', 'getprop', 'sys.boot_completed')) !== '1')
    throw Error('Wait until ' + serial + ' has finished booting, then retry.')
  if (!(Number(await device('shell', 'getprop', 'ro.build.version.sdk')) >= 28))
    throw Error('Use an Android 9 (API 28) or newer emulator.')
  try {
    const installed = await device('install', '-r', apk)
    if (!installed.includes('Success')) throw Error(installed || 'Preview installation failed.')
  } catch (error) {
    if (String(error).includes('INSTALL_FAILED_UPDATE_INCOMPATIBLE'))
      throw Error(
        'This emulator has a preview signed by another build. Uninstall Gen5W Studio Preview on ' +
          serial +
          ' to remove its cached preview data, then retry.',
      )
    throw error
  }
  await device('shell', 'run-as', app, 'rm', '-f', 'files/state.json')
  const stop = async () => {
    await execute(adb, ['-s', serial, 'shell', 'am', 'force-stop', app], { timeout: 5000, windowsHide: true })
  }
  try {
    const result = await device('shell', 'am', 'start', '-S', '-W', '-n', app + '/.PreviewActivity')
    if (!result.includes('Status: ok')) throw Error(result || 'Could not start the preview activity.')
  } catch (error) {
    await stop().catch(() => {})
    throw error
  }
  return {
    serial,
    stop,
    async publish(name, bytes) {
      const write = 'mkdir -p files && cat > files/incoming && mv files/incoming files/' + name
      await command(['-s', serial, 'shell', '-T', 'run-as', app, 'sh', '-c', "'" + write + "'"], bytes)
    },
  }
}

export function androidPreview() {
  return previewSession({
    packaged: electron.isPackaged,
    autoStart: process.argv.includes('--android-preview'),
    lockFile: join(electron.getPath('appData'), 'gen5w-preview.sqlite'),
    launch,
  })
}
