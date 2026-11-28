import { createApp } from 'vue'
import './style.css'
import App from './App.vue'

const app = createApp(App)

app.config.errorHandler = function (err, vm, info) {
  if (window.autoglmFatal) {
    window.autoglmFatal('Vue error: ' + (err && (err.stack || err)) + '\n' + info)
  }
  console.error(err)
}

function mountApp() {
  if (!document.getElementById('app')) return
  app.mount('#app')
}

// Old Android WebViews may ignore `defer` on local file:// pages.
// Mount only after the DOM is parsed so #app always exists.
if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', mountApp)
} else {
  mountApp()
}
