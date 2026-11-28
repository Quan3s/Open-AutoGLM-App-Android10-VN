import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// Android 10 devices often ship an old WebView. Keep the bundle at a
// Chrome 74 level and emit a classic script: Android WebView loads
// file:///android_asset/www/index.html, where ES modules + crossorigin
// attributes are unreliable.
const androidWebViewCompat = {
  name: 'android-webview-file-compat',
  transformIndexHtml(html) {
    return html
      // Keep `defer`: a classic script in <head> would run before
      // <div id="app"> exists, so Vue would mount into nothing (black screen).
      .replace(/ type="module"/g, ' defer')
      .replace(/ crossorigin(?=[\s=>])/g, '')
  },
}

export default defineConfig({
  plugins: [vue(), androidWebViewCompat],
  base: './', // Ensure relative paths for file:// protocol
  build: {
    outDir: '../app/src/main/assets/www',
    emptyOutDir: true,
    target: 'chrome74',
    cssTarget: 'chrome74',
    rollupOptions: {
      output: {
        format: 'iife',
        inlineDynamicImports: true,
      },
    },
  },
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  }
})
