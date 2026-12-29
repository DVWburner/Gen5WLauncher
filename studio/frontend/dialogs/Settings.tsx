import { useEffect, useState } from 'react'
import { Settings, Smartphone, Terminal } from 'lucide-react'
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

const previewActions = {
  idle: 'Start preview',
  starting: 'Cancel startup',
  running: 'Stop preview',
  stopping: 'Stopping…',
  error: 'Retry preview',
}

export function StudioSettings({ s }: Props) {
  const [cli, setCli] = useState<CliStatus>()
  const { android } = s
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
      <section className="mt-4 border-t border-slate-700 pt-4">
        <div className="row">
          <Smartphone />
          <strong>Android preview</strong>
          <button
            className="ml-auto"
            disabled={!android || android.phase === 'stopping'}
            onClick={() => void s.run(s.toggleAndroid)}
          >
            {android ? previewActions[android.phase] : 'Loading…'}
          </button>
        </div>
        {android?.phase === 'error' && <p role="alert">{android.message}</p>}
        <p role="status">
          {android?.phase === 'running'
            ? 'Connected to ' +
              android.serial +
              '. ' +
              (s.pack ? 'Live edits appear on the emulator.' : 'Open a project to start mirroring.')
            : android?.phase === 'starting'
              ? 'Preparing Android preview. You can close Settings and continue editing.'
              : 'See live edits on an Android emulator using the launcher’s renderer.'}
        </p>
        {android && (
          <details open={android.phase === 'error'}>
            <summary className="cursor-pointer text-teal-300">Setup requirements</summary>
            {android.packaged && (
              <p>Studio includes the preview APK. No separate Java installation is needed.</p>
            )}
            <ol className="ml-5 mt-2 list-decimal space-y-1 text-slate-300">
              {!android.packaged && (
                <li>
                  Install JDK 17 or newer. Set <code>JAVA_HOME</code> or put the JDK tools on{' '}
                  <code>PATH</code>.
                </li>
              )}
              <li>
                In Android Studio’s SDK Manager, install Android SDK Platform-Tools and Android Emulator
                {!android.packaged && ', plus SDK Platform 35 and Build Tools 35.0.0'}. For a custom SDK
                location, set <code>ANDROID_HOME</code> and restart Studio.
              </li>
              <li>
                In Device Manager, create an Android 9 or newer virtual device named <code>Gen5W</code> for
                automatic startup, or start one emulator manually.
              </li>
            </ol>
          </details>
        )}
      </section>
    </>
  )
}
