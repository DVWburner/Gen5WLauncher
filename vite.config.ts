import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { viteSingleFile } from 'vite-plugin-singlefile'

const backend = { target: 'http://127.0.0.1:8471', changeOrigin: false }

export default defineConfig({
  plugins: [react(), tailwindcss(), viteSingleFile()],
  build: { outDir: 'studio/dist' },
  server: {
    proxy: { '/api': backend },
  },
})
