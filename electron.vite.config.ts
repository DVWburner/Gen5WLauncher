import { resolve } from 'node:path'
import { defineConfig } from 'electron-vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { viteSingleFile } from 'vite-plugin-singlefile'

export default defineConfig({
  main: {
    build: { rollupOptions: { input: { index: resolve('studio/desktop/main.ts') } } },
  },
  renderer: {
    root: '.',
    plugins: [react(), tailwindcss(), viteSingleFile()],
    build: { outDir: 'studio/dist', rollupOptions: { input: resolve('index.html') } },
  },
})
