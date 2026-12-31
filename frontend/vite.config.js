import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  // 统计页按需加载图表，单独缓存底层渲染库。
  build: {
    rolldownOptions: {
      output: {
        codeSplitting: {
          groups: [{ name: 'zrender', test: /[\\/]node_modules[\\/]zrender[\\/]/ }],
        },
      },
    },
  },
  server: {
    proxy: {
      '/api': 'http://127.0.0.1:8080',
    },
  },
})
