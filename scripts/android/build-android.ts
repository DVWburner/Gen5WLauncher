import { randomBytes } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  renameSync,
  rmSync,
  writeFileSync,
} from 'node:fs'
import { delimiter, dirname, join, resolve } from 'node:path'
import { unzipSync, zipSync } from 'fflate'
import { SaxesParser } from 'saxes'
import { studioPackage } from '../studio/distribution.ts'
import { launcherSigning, verifyPublisher, type Signing } from './signing.ts'
import { launcherVersion } from '../version.ts'
import {
  digest,
  installerName,
  launcherArchives,
  officialInstaller,
  packageName,
  shellScript,
  sourceText,
} from './android-package.ts'

const toolsHome = process.env.JAVA_HOME
const javaTool = (name: string) => (toolsHome ? join(toolsHome, 'bin', name) : name)
const sdk = resolve(process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT || '.build-tools/android-sdk')
const android = join(sdk, 'platforms/android-28/android.jar')
const launcher = 'android/app/java/com/gen5w/launcher'
const ipc = 'android/shared/java/com/gen5w/launcher/ipc'

function run(exe: string, ...args: string[]) {
  execFileSync(exe, args, { stdio: 'inherit' })
}

function sources(dir: string) {
  return readdirSync(dir, { recursive: true, encoding: 'utf8' })
    .filter((name) => name.endsWith('.java'))
    .sort()
    .map((name) => join(dir, name))
}

function compile(dest: string, files: string[], classpath: string[] = []) {
  mkdirSync(dest, { recursive: true })
  run(
    javaTool('javac'),
    '--release',
    '8',
    '-encoding',
    'UTF-8',
    '-Xlint:-options',
    '-nowarn',
    ...(classpath.length ? ['-cp', classpath.join(delimiter)] : []),
    '-d',
    dest,
    ...files,
  )
}

function verifySources() {
  for (const path of [
    'android/shared/java',
    'android/service/java',
    'android/app/java',
    'tests/android/host',
  ].flatMap(sources)) {
    if (/\bhmgapi\.(client|engine)\b/i.test(sourceText(path)))
      throw new Error(`Unexpected HMG-API reference in ${path}`)
  }
  const assets = 'android/app/assets/packs/default'
  JSON.parse(sourceText(join(assets, 'layout.json')))
  for (const name of readdirSync(join(assets, 'icons')).filter((name) => name.endsWith('.svg'))) {
    let root = ''
    const parser = new SaxesParser({ xmlns: true })
    parser.on('opentag', (tag) => {
      root ||= tag.local
    })
    parser.write(sourceText(join(assets, 'icons', name))).close()
    if (root !== 'svg') throw new Error(`Invalid SVG in ${name}`)
  }
}

function hostTests(dir: string) {
  compile(dir, [
    ...[
      'TemperatureNormalizer',
      'NowPlayingNormalizer',
      'AppSearchMatcher',
      'DriverProfileNormalizer',
      'HybridEconomy',
      'VisibilityRuleEvaluator',
      'UtilityModeSpec',
      'WindowCommandSpec',
    ].map((name) => `${ipc}/${name}.java`),
    ...['StoreTlsHelper', 'StoreThemeListing', 'ThemeStoreClient'].map(
      (name) => `${launcher}/store/${name}.java`,
    ),
    `${launcher}/render/SafeThemeZipExtractor.java`,
    ...sources('tests/android/host'),
    ...sources(`${launcher}/model`),
  ])
  for (const test of [
    'ThemeStoreHostTest',
    'com.gen5w.launcher.ipc.HybridEconomyTest',
    'VisibilityRuleEvaluatorTest',
  ])
    run(javaTool('java'), '-cp', dir, test)
}

function androidTools() {
  if (!existsSync(android))
    throw new Error('Set ANDROID_HOME to an SDK with platform android-28 and Build Tools.')
  const dir = join(sdk, 'build-tools')
  const versions = existsSync(dir)
    ? readdirSync(dir)
        .filter((v) => existsSync(join(dir, v, 'lib/d8.jar')))
        .sort((a, b) => a.localeCompare(b, 'en', { numeric: true }))
    : []
  const version = process.env.GEN5W_BUILD_TOOLS || versions.at(-1)
  if (!version || !existsSync(join(dir, version, 'lib/d8.jar')))
    throw new Error('Install Android Build Tools with D8.')
  return join(dir, version)
}

function dex(tools: string, work: string, target: string, ...classes: string[]) {
  const version = process.env.GEN5W_D8_VERSION
  const d8 = join(version ? join(sdk, 'build-tools', version) : tools, 'lib/d8.jar')
  const input = join(work, 'input.jar')
  run(javaTool('jar'), 'cf', input, ...classes.flatMap((dir) => ['-C', dir, '.']))
  run(
    javaTool('java'),
    '-Xmx1024M',
    '-cp',
    d8,
    'com.android.tools.r8.D8',
    '--release',
    '--min-api',
    '19',
    '--lib',
    android,
    '--output',
    target,
    input,
  )
}

const diagnostics = {
  map: { dir: 'tools/map-diagnostic', name: 'map-probe.jar', output: 'Gen5W-Map-Probe-USB.zip' },
  sensor: {
    dir: 'tools/sensor-diagnostic',
    name: 'sensor-diag.jar',
    output: 'Gen5W-Sensor-Diagnostic-USB.zip',
  },
}

function buildDiagnostic(target: keyof typeof diagnostics, work: string) {
  const { dir, name, output } = diagnostics[target]
  const tools = androidTools()
  const classes = join(work, 'classes')
  compile(classes, sources(join(dir, 'java')), [android])
  const jar = join(work, name)
  dex(tools, work, jar, classes)
  const data = readFileSync(jar)
  if (!unzipSync(data)['classes.dex']) throw new Error(`Missing classes.dex in ${name}`)
  const archive = zipSync(
    {
      [name]: data,
      'NEMESIS.data': Buffer.from(sourceText(join(dir, 'NEMESIS.data'))),
      'NEMESIS.sh': [shellScript(join(dir, 'NEMESIS.sh')), { attrs: 0o100755 << 16 }],
      'README.txt': Buffer.from(sourceText(join(dir, 'README.txt'))),
    },
    { os: 3, attrs: 0o100644 << 16 },
  )
  emit(output, archive)
}

function emit(name: string, data: Uint8Array, output = 'dist') {
  mkdirSync(output, { recursive: true })
  const path = join(output, name)
  const temp = join(work, name)
  writeFileSync(temp, data)
  renameSync(temp, path)
  console.log('Built', path)
}

async function packageResources(tools: string, work: string) {
  const apk = join(work, 'base.apk')
  const oem =
    process.env.GEN5W_FRAMEWORK_RES || (existsSync('oem/framework-res.apk') && 'oem/framework-res.apk')
  let manifest = 'android/app/AndroidManifest.xml'
  let reference: ReturnType<typeof unzipSync> | undefined
  if (!oem) {
    const xml = sourceText(manifest)
    if (digest(xml) !== 'f1cc73f5c120518ea2208cbdeb84d8af4ed361a9f91b1ba02cf55a5305c398c5')
      throw new Error('AndroidManifest.xml changed. Set GEN5W_FRAMEWORK_RES to compile android:disableSS.')
    const usb = unzipSync(await officialInstaller())
    const pkg = unzipSync(usb['packages/gen5w.launcher.zip'])
    reference = unzipSync(pkg['app/Gen5WLauncher.apk'])
    console.log('Using the original compiled OEM manifest from the verified upstream release.')
    manifest = join(work, 'AndroidManifest.xml')
    writeFileSync(manifest, xml.replaceAll('android:disableSS="true"', ''))
  }
  const generated = join(work, 'gen')
  mkdirSync(generated)
  run(
    join(tools, 'aapt'),
    'package',
    '-f',
    '-m',
    '-J',
    generated,
    '-S',
    'android/app/res',
    '-A',
    'android/app/assets',
    '-M',
    manifest,
    '-I',
    oem || android,
    '-F',
    apk,
  )
  if (reference) {
    const resources = unzipSync(readFileSync(apk))['resources.arsc']
    if (!Buffer.from(resources).equals(reference['resources.arsc']))
      throw new Error(
        'Compiled resource table differs from upstream. Set GEN5W_FRAMEWORK_RES to rebuild the manifest.',
      )
    writeFileSync(manifest, reference['AndroidManifest.xml'])
    run(javaTool('jar'), 'uf', apk, '-C', work, 'AndroidManifest.xml')
  }
  return { apk, generated }
}

function signApk(tools: string, work: string, apk: string, signing: Signing) {
  const aligned = join(work, 'aligned.apk')
  const signed = join(work, 'Gen5WLauncher.apk')
  run(join(tools, 'zipalign'), '-f', '4', apk, aligned)
  const { key } = signing
  if (signing.kind === 'development') {
    const { passwordFile } = signing
    mkdirSync(dirname(key), { recursive: true, mode: 0o700 })
    if (!existsSync(passwordFile)) {
      if (existsSync(key)) throw new Error(`Restore ${passwordFile} for the existing development keystore.`)
      writeFileSync(passwordFile, randomBytes(32).toString('hex'), { mode: 0o600, flag: 'wx' })
    }
    if (!existsSync(key))
      run(
        javaTool('keytool'),
        '-genkeypair',
        '-keystore',
        key,
        '-storetype',
        'PKCS12',
        '-storepass:file',
        passwordFile,
        '-alias',
        'gen5wlauncher',
        '-keyalg',
        'RSA',
        '-keysize',
        '2048',
        '-validity',
        '10000',
        '-dname',
        'CN=Gen5W Launcher',
      )
  }
  const signer = join(tools, 'lib/apksigner.jar')
  run(
    javaTool('java'),
    '-jar',
    signer,
    'sign',
    '--ks',
    key,
    '--ks-pass',
    signing.kind === 'development' ? 'file:' + signing.passwordFile : 'env:GEN5W_KEYSTORE_PASS',
    '--min-sdk-version',
    '19',
    '--v1-signing-enabled',
    'true',
    '--v2-signing-enabled',
    'false',
    '--out',
    signed,
    aligned,
  )
  const report = execFileSync(
    javaTool('java'),
    ['-jar', signer, 'verify', '--print-certs', '--verbose', '--min-sdk-version', '19', signed],
    { encoding: 'utf8' },
  )
  process.stdout.write(report)
  if (signing.kind === 'release') verifyPublisher(report)
  run(join(tools, 'zipalign'), '-c', '4', signed)
  const tree = execFileSync(join(tools, 'aapt'), ['dump', 'xmltree', signed, 'AndroidManifest.xml'], {
    encoding: 'utf8',
  })
  if ((tree.match(/0x0101040f.*0xffffffff/g) ?? []).length !== 2)
    throw new Error('Expected android:disableSS=true on both activities')
  for (const name of [
    'android.intent.category.HOME',
    'ThemeManagerActivity',
    'android.permission.INTERNET',
    'android.intent.category.LAUNCHER',
  ])
    if (!tree.includes(name)) throw new Error(`Missing ${name} in compiled manifest`)
  return readFileSync(signed)
}

async function buildLauncher(version: string, work: string, signing: Signing) {
  const tools = androidTools()
  const { apk, generated } = await packageResources(tools, work)
  const shared = join(work, 'shared')
  const service = join(work, 'service')
  const jar = join(work, 'home-switcher.jar')
  const classes = join(work, 'app')
  compile(shared, sources('android/shared/java'), [android])
  compile(service, sources('android/service/java'), [android, shared])
  dex(tools, work, jar, service, shared)
  compile(classes, [...sources('android/app/java'), ...sources(generated)], [android, shared])
  dex(tools, work, work, classes, shared)
  run(javaTool('jar'), 'uf', apk, '-C', work, 'classes.dex')
  const signed = signApk(tools, work, apk, signing)
  const { inner, usb } = launcherArchives(version, signed, readFileSync(jar))
  const studio = signing.kind === 'release' ? studioPackage(version, usb) : undefined
  emit(packageName(version), inner, signing.output)
  emit(installerName(version), usb, signing.output)
  if (studio) emit(studio.name, studio.data)
}

const target = process.argv[2] ?? 'launcher'
if (process.argv.length > 3) throw new Error('Expected a single Android build target.')
mkdirSync('build', { recursive: true })
const work = mkdtempSync(join('build', 'android-'))
try {
  if (target === 'map' || target === 'sensor') buildDiagnostic(target, work)
  else if (target === 'host' || target === 'launcher' || target === 'release') {
    const signing = target === 'host' ? undefined : launcherSigning(target)
    const version = launcherVersion()
    verifySources()
    hostTests(join(work, 'host'))
    if (signing) await buildLauncher(version, work, signing)
  } else throw new Error('Expected launcher, release, host, map or sensor')
} finally {
  rmSync(work, { recursive: true, force: true })
}
