import { execFileSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { _electron } from 'playwright'
import { expect } from '@playwright/test'
import { strToU8, zipSync } from 'fflate'
import sharp from 'sharp'
import { studioCli } from '../desktop/cli.ts'
import { previewSdk } from '../../scripts/android/preview-sdk.ts'
import { emulatorSerial } from '../../scripts/android/preview-session.ts'

const { adb } = previewSdk(process.cwd())
const requested = process.argv[2] ?? process.env.ANDROID_SERIAL
const original = 'd43486'
const patched = '3468ac'
const edited = '18b68e'
const layout = {
  id: 'preview-smoke',
  name: 'Android preview smoke test',
  tokens: { showSystemBar: false },
  background: { type: 'solid', primaryColor: '#FF' + original, dimColor: '#00000000' },
  root: { id: 'root', type: 'panel', layout: 'freeform', style: { transparent: true }, children: [] },
}

async function screenCoverage(serial: string, rgb: string) {
  const png = execFileSync(adb, ['-s', serial, 'exec-out', 'screencap', '-p'], {
    maxBuffer: 32 * 1024 * 1024,
    timeout: 5000,
  })
  const pixels = await sharp(png).removeAlpha().raw().toBuffer()
  const target = parseInt(rgb, 16)
  let count = 0
  for (let i = 0; i < pixels.length; i += 3) {
    if (pixels.readUIntBE(i, 3) === target) count++
  }
  return count / (pixels.length / 3)
}

const temp = mkdtempSync(join(tmpdir(), 'android-smoke-'))
const project = join(temp, 'project')
mkdirSync(project)
const profile = join(temp, 'profile')
const studio = await _electron.launch({
  executablePath: process.env.STUDIO_EXECUTABLE,
  args: [...(process.env.STUDIO_EXECUTABLE ? [] : ['.']), '--user-data-dir=' + profile, '--enable-cli'],
  env: { ...process.env, ...(requested ? { ANDROID_SERIAL: requested } : {}) },
  chromiumSandbox: !(process.platform === 'linux' && process.env.CI === 'true'),
})
try {
  studio.process().stdout?.pipe(process.stdout)
  studio.process().stderr?.pipe(process.stderr)
  const page = await studio.firstWindow()
  await studio.evaluate(({ dialog }, project) => {
    dialog.showOpenDialog = async () => ({ canceled: false, filePaths: [project] })
  }, project)
  const settings = page.getByRole('button', { name: 'Settings', exact: true })
  const close = page.getByRole('button', { name: 'Close', exact: true })
  await settings.click()
  await page.getByRole('button', { name: 'Start preview' }).click()
  await expect(page.getByRole('button', { name: 'Stop preview' }).or(page.getByRole('alert'))).toBeVisible({
    timeout: 240000,
  })
  if (await page.getByRole('alert').count()) throw Error(await page.getByRole('alert').first().innerText())
  await close.click()
  const serial = emulatorSerial(execFileSync(adb, ['devices'], { encoding: 'utf8' }), requested)
  const canvas = page.locator('canvas[data-preview]')
  await page.locator('input[accept=".zip"]').setInputFiles({
    name: 'preview-smoke.zip',
    mimeType: 'application/zip',
    buffer: Buffer.from(zipSync({ 'layout.json': strToU8(JSON.stringify(layout)) })),
  })
  await expect(canvas).toHaveAttribute('aria-label', 'Theme preview, ' + layout.name)

  await expect(page.getByText('Android preview', { exact: true })).toBeVisible()
  async function check(step: string, rgb: string) {
    const center = () =>
      canvas.evaluate((c: HTMLCanvasElement) => {
        const pixel = c.getContext('2d')!.getImageData(c.width / 2, c.height / 2, 1, 1)
        return Array.from(pixel.data.slice(0, 3))
      })
    await expect.poll(center, step + ' in Studio').toEqual([...Buffer.from(rgb, 'hex')])
    // Require a large exact match, allowing for letterboxing and Android system bars.
    await expect
      .poll(() => screenCoverage(serial, rgb), { message: `${step} on ${serial} (#${rgb})`, timeout: 15000 })
      .toBeGreaterThan(0.1)
    console.log(`${step} matched #${rgb} in Studio and on ${serial}`)
  }

  await check('Import', original)
  const cli = studioCli(profile)
  const [{ key }] = cli(['list'])
  const { revision } = cli(['get', key])
  cli(
    ['patch', key, revision],
    JSON.stringify({ background: { ...layout.background, primaryColor: '#FF' + patched } }),
  )
  await check('CLI patch', patched)
  await page.getByRole('button', { name: 'Theme', exact: true }).click()
  await page.getByText('Background', { exact: true }).click()
  await page.getByLabel('Primary Color', { exact: true }).fill('#FF' + edited)
  await check('Edit', edited)
  await page.getByTitle('Undo', { exact: true }).click()
  await check('Undo', patched)
  await settings.click()
  await page.getByRole('button', { name: 'Stop preview' }).click()
  await expect(page.getByRole('button', { name: 'Start preview' })).toBeEnabled({ timeout: 10000 })
  await close.click()
  await expect(page.getByText('Android preview', { exact: true })).toBeHidden()
} finally {
  await studio.close()
  rmSync(temp, { recursive: true, force: true })
}
