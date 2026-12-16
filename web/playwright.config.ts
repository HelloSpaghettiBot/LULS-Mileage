import {defineConfig} from '@playwright/test';
export default defineConfig({testDir:'./e2e',timeout:60_000,expect:{timeout:12_000},fullyParallel:false,workers:1,
  reporter:[['list']],use:{baseURL:'http://127.0.0.1:5173/mileage/',trace:'retain-on-failure',headless:true},
  webServer:{command:'python3 ../scripts/serve-web.py',url:'http://127.0.0.1:5173/mileage/',reuseExistingServer:false,timeout:60_000}});
