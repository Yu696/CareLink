import { defineConfig } from '@playwright/test'
import { randomUUID } from 'node:crypto'

const pass = process.env.CARELINK_DEMO_PASSWORD ||= randomUUID()
const java = 'java -XX:ActiveProcessorCount=3 -Xmx320m -jar ../backend/carelink-'
export default defineConfig({
  workers: 1,
  timeout: 60000,
  expect: { timeout: 15000 },
  testDir: './tests',
  use: {
    baseURL: 'http://127.0.0.1:5173',
    channel: process.env.PLAYWRIGHT_CHANNEL || 'msedge',
  },
  webServer: [
    { command:'node tests/deepseek-fixture.mjs', url:'http://127.0.0.1:18169' },
    {
      command: java + 'yu/target/carelink-yu-0.1.0-SNAPSHOT.jar --spring.profiles.active=demo --carelink.ai.base-url=http://127.0.0.1:18169',
      env: { CARELINK_DEMO_PASSWORD: pass, CARELINK_AI_BASE_URL:'http://127.0.0.1:18169', DEEPSEEK_API_KEY:'fixture-only' },
      url: 'http://127.0.0.1:8081/v3/api-docs',
      timeout: 150000,
    },
    {
      command: java + 'gateway/target/carelink-gateway-0.1.0-SNAPSHOT.jar --spring.profiles.active=demo',
      url: 'http://127.0.0.1:8080/api/v1/auth/me',
      timeout: 150000,
    },
    { command: 'npm run preview -- --port 5173 --strictPort', url: 'http://127.0.0.1:5173' },
  ],
})
