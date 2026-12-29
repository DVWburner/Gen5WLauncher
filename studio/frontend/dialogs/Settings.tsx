import { useEffect, useState } from 'react'
import { Settings, Terminal } from 'lucide-react'
import { api } from '../api.ts'
import type { Studio } from '../useStudio.ts'

type Props = { s: Studio }

export function SettingsButton({ s }: Props) {
  return (
    <button title="Settings" aria-label="Settings" disabled={s.busy} onClick={() => s.open('settings')}>
      <Settings />
    </button>
  )
}

type CliStatus = { enabled: boolean; error?: string }

export function StudioSettings({ s }: Props) {
  const [cli, setCli] = useState<CliStatus>()
  useEffect(() => {
    void api<CliStatus>('settings/cli').then(setCli, (error) =>
      setCli({ enabled: false, error: error.message }),
    )
  }, [])
  return (
    <>
      <div className="row">
        <Terminal />
        <strong id="cli-access">CLI access</strong>
        <button
          className="ml-auto cli-switch"
          role="switch"
          aria-labelledby="cli-access"
          aria-describedby="cli-description"
          aria-checked={!!cli?.enabled}
          disabled={!cli}
          onClick={() =>
            void s.run(async () => {
              setCli(await api<CliStatus>('settings/cli', { enabled: !cli?.enabled }, 'PUT'))
            })
          }
        >
          {cli ? (cli.enabled ? 'On' : 'Off') : 'Loading…'}
        </button>
      </div>
      <p id="cli-description">
        Allow local tools running under your account to read, edit and export Studio projects. Changes take
        effect immediately. Studio remembers this setting on this computer.
      </p>
      {cli?.error && <p role="alert">{cli.error}</p>}
    </>
  )
}
