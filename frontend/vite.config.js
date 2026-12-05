// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import { defineConfig } from 'vite';
export default defineConfig({
  plugins: [{
    name: 'wind-local-fonts',
    enforce: 'pre',
    transform(code, id) {
      if (!id.endsWith('/vendor/aliyun-wind.css')) return;
      return code.replace(/@font-face\s*\{[^}]*\}/g, block =>
        block.includes('font-family: WindIcon') ? '@font-face{font-family:WindIcon;src:url(/fonts/aliyun-wind-icons.woff2) format("woff2");font-display:swap;}' :
        block.includes('font-family: NextIcon') ? '@font-face{font-family:NextIcon;src:url(/fonts/aliyun-wind.woff2) format("woff2");font-display:swap;}' : '')
        .replace(/font-family:\s*Roboto,/g, 'font-family: Arial,');
    },
  }],
  server: { proxy: { '/api': 'http://127.0.0.1:18972' } },
  css: { lightningcss: { errorRecovery: true } },
  build: { chunkSizeWarningLimit: 1600 },
});
