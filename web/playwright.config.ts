import {defineConfig} from '@playwright/test';
export default defineConfig({testDir:'./e2e',timeout:60_000,expect:{timeout:12_000},fullyParallel:false,workers:1,
  reporter:[['list']],use:{baseURL:'http://127.0.0.1:5173',trace:'retain-on-failure',headless:true},
  webServer:{command:'npm exec vite preview -- --host 127.0.0.1 --port 5173 --strictPort',url:'http://127.0.0.1:5173',reuseExistingServer:false,timeout:60_000}});
