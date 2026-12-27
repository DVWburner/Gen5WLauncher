import { readFileSync } from 'node:fs'
import { unzipSync, zipSync } from 'fflate'

export function sourceText(path: string) {
  return readFileSync(path, 'utf8')
    .replace(/^\uFEFF/, '')
    .replace(/\r\n?/g, '\n')
}

export const packageName = (version: string) => `gen5w-launcher-${version}-nemesis-package.zip`
export const installerName = (version: string) => `gen5w-launcher-${version}-nemesis.zip`

const forbidden =
  /(?:^|[|;&\s(])(awk|sed|head|tail|tr|cut|sort|uniq|wc|find|xargs|md5sum|sha1sum|sha256sum|killall|pkill|stat|dirname|basename|seq|expr|tee|busybox|umount\s+-l)(?=\s|$|[|;&)])/i

export function shellScript(path: string) {
  const script = sourceText(path)
  if (!script.startsWith('#!/system/bin/sh\n')) throw new Error(`Missing KitKat shebang in ${path}`)
  for (const [i, line] of script.split('\n').entries()) {
    if (/^\s*#/.test(line)) continue
    const cmd = line.replace(/(?<!["'$])\s#.*$/, '').match(forbidden)?.[1]
    if (cmd) throw new Error(`${path}:${i + 1} uses ${cmd}, unavailable on Gen5W KitKat`)
  }
  return Buffer.from(script)
}

export function launcherArchives(version: string, apk: Buffer, service: Buffer) {
  if (!unzipSync(service)['classes.dex']) throw new Error('Missing classes.dex in HomeSwitcher')
  const meta = sourceText('android/nemesis/NEMESIS.data.in').replaceAll('@PACKAGE_VERSION@', version)
  for (const field of [
    'id=gen5w.launcher',
    'type=application,service',
    `package-version=${version}`,
    'name=Gen5W Theme Launcher',
    'short-desc="Themed Homescreen Replacement"',
    'detailed-desc="Replaces the main homescreen. Download and make custom themes from https://market.ioniqthemes.com"',
  ]) {
    if (!meta.split('\n').includes(field)) throw new Error(`NEMESIS.data missing ${field}`)
  }
  if (/^depends=|hmgapi/im.test(meta)) throw new Error('Launcher must remain standalone')
  const inner = zipSync({
    'app/Gen5WLauncher.apk': apk,
    'NEMESIS.data': Buffer.from(meta),
    'scripts/postinstall.sh': shellScript('android/nemesis/scripts/postinstall.sh'),
    'scripts/preinstall.sh': shellScript('android/nemesis/scripts/preinstall.sh'),
    'scripts/preuninstall.sh': shellScript('android/nemesis/scripts/preuninstall.sh'),
    'svc/home-switcher.jar': service,
    'svc/home-switcher.sh': shellScript('android/nemesis/svc/home-switcher.sh'),
  })
  const readme = sourceText('android/nemesis/README.txt')
    .replaceAll('@NAME@', 'Gen5W Theme Launcher')
    .replaceAll('@VERSION@', version)
    .replaceAll('@PACKAGE_ID@', 'gen5w.launcher')
  const usb = zipSync({
    'NEMESIS.data': Buffer.from('[nemesis]\nversion=1.0\ntype=install\npath=packages/gen5w.launcher.zip\n'),
    'packages/gen5w.launcher.zip': inner,
    'README.txt': Buffer.from(readme),
  })
  return { inner, usb }
}
