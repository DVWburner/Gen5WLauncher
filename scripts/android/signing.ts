import { statSync } from 'node:fs'
import { join } from 'node:path'

const publisherSha256 = '5f1e2c1ecf25f916856b849830990fe9f1b0ed8360960f22db80d5f8d80eedf2'
const developmentKeys = join('keys', 'development')
export const developmentDist = join('dist', 'development')

export type Signing =
  | { kind: 'development'; key: string; passwordFile: string; output: string }
  | { kind: 'release'; key: string; output: string }

export function launcherSigning(target: 'launcher' | 'package' | 'release'): Signing {
  if (target !== 'release')
    return {
      kind: 'development',
      key: join(developmentKeys, 'gen5w-launcher-app.p12'),
      passwordFile: join(developmentKeys, 'gen5w-launcher-app.pass'),
      output: developmentDist,
    }

  const key = join('keys', 'gen5w-launcher-app.p12')
  if (!statSync(key, { throwIfNoEntry: false })?.isFile())
    throw new Error(`Release requires the existing publisher keystore at ${key}.`)
  if (!process.env.GEN5W_KEYSTORE_PASS)
    throw new Error('Set GEN5W_KEYSTORE_PASS to the publisher keystore password for release.')
  return { kind: 'release', key, output: 'dist' }
}

export function verifyPublisher(report: string) {
  const counts = report.match(/^Number of signers:.*$/gm)
  const digests = report.match(/^Signer #\d+ certificate SHA-256 digest:.*$/gm)
  if (
    counts?.length !== 1 ||
    counts[0] !== 'Number of signers: 1' ||
    digests?.length !== 1 ||
    digests[0].toLowerCase() !== `signer #1 certificate sha-256 digest: ${publisherSha256}`
  )
    throw new Error(
      `Release APK must have exactly one signer with publisher certificate SHA-256 ${publisherSha256}.`,
    )
}
