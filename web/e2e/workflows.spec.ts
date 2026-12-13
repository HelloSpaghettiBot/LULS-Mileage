import {test,expect,type Page} from '@playwright/test';
import {join} from 'node:path';
const ownerEmail='browser-owner@example.test',password='browser-test-password-only',managerEmail='browser-manager@example.test';
const artifact=(name:string)=>join(process.env.MILEAGE_ARTIFACTS||'/tmp',name);
async function nav(page:Page,name:string){await page.getByRole('navigation',{name:'Main navigation'}).getByRole('button',{name,exact:true}).click();}
async function add(page:Page,origin:string,classification='business',notes=''){
  await page.getByRole('button',{name:'＋ Add drive',exact:true}).click();const dialog=page.getByRole('dialog');
  await dialog.getByLabel('Origin',{exact:true}).fill(origin);await dialog.getByLabel('Destination',{exact:true}).fill('Synthetic client office');
  await dialog.getByLabel('Distance in meters',{exact:true}).fill('16093.44');await dialog.getByLabel('Employer USD per mile',{exact:true}).fill('0.725');
  await dialog.getByRole('combobox',{name:'Classification',exact:true}).selectOption(classification);await dialog.getByLabel('Private notes',{exact:true}).fill(notes);
  await dialog.getByRole('button',{name:'Save trip',exact:true}).click();await expect(dialog).not.toBeVisible();
}
async function login(page:Page,email:string){
  await nav(page,'Settings');await page.getByRole('button',{name:/^Sign in(?: again)?$/}).click();const d=page.getByRole('dialog');
  await d.getByLabel('Username or email',{exact:true}).fill(email);await d.getByLabel('Password',{exact:true}).fill(password);await d.getByRole('button',{name:'Sign in',exact:true}).click();await expect(d).not.toBeVisible();
}
test.beforeAll(async({request})=>{
  const response=await request.post('http://127.0.0.1:8765/api/v1/auth/register',{headers:{'X-Bootstrap-Token':process.env.E2E_BOOTSTRAP!},data:{email:ownerEmail,password}});expect([201,409]).toContain(response.status());
});
test('mobile guest entry, local reload, offline shell and CSV preview',async({page,context})=>{
  await page.setViewportSize({width:390,height:844});await page.goto('/');await expect(page.getByRole('heading',{name:'Every mile, accounted for.'})).toBeVisible();
  await expect(page.getByText('This browser, including iPhone Safari, cannot record drives in the background.',{exact:false})).toBeVisible();
  await add(page,'Synthetic guest start','unclassified');await nav(page,'Drives');await expect(page.getByText('Synthetic guest start',{exact:false}).first()).toBeVisible();
  await page.getByRole('button',{name:'Classify Synthetic guest start as business',exact:true}).click();await page.screenshot({path:artifact('browser-mobile-drives.png'),fullPage:true});
  await page.evaluate(async()=>{await navigator.serviceWorker.ready;if(!navigator.serviceWorker.controller)await new Promise<void>(resolve=>navigator.serviceWorker.addEventListener('controllerchange',()=>resolve(),{once:true}));});
  await context.setOffline(true);await page.reload();await expect(page.getByRole('heading',{name:'Every mile, accounted for.'})).toBeVisible();await nav(page,'Drives');
  await expect(page.getByText('Synthetic guest start',{exact:false}).first()).toBeVisible();await page.getByRole('button',{name:'Classify Synthetic guest start as personal',exact:true}).click();
  await context.setOffline(false);await page.getByRole('button',{name:'Import CSV',exact:true}).click();
  await page.locator('#csv-upload').setInputFiles({name:'synthetic.csv',mimeType:'text/csv',buffer:Buffer.from('started_at,distance_m,origin\n2026-01-01T12:00:00Z,1609.344,Imported synthetic origin')});
  await expect(page.getByRole('dialog',{name:'Review CSV import'})).toBeVisible();await page.getByRole('button',{name:'Confirm import',exact:true}).click();await expect(page.getByText('Imported 1 trips. Existing matches skipped.',{exact:false})).toBeVisible();
  const noOverflow=await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth);expect(noOverflow).toBe(true);
});
test('one owner and manager share only submitted business reports',async({page,browser,context})=>{
  await page.setViewportSize({width:1440,height:1000});await page.goto('/');await login(page,ownerEmail);
  await add(page,'Synthetic business origin','business','PRIVATE-NOTE-MUST-NOT-BE-SHARED');
  await add(page,'PERSONAL-HOME-MUST-NOT-BE-SHARED','personal');
  await add(page,'Synthetic rule origin','unclassified');
  await nav(page,'Settings');await page.getByRole('button',{name:'Route rules',exact:true}).click();
  await page.getByRole('button',{name:'＋ Add',exact:true}).click();const rule=page.getByRole('dialog');
  await rule.getByLabel('Name',{exact:true}).fill('Explicit test route');await rule.getByLabel('Origin label (exact match)',{exact:true}).fill('Synthetic rule origin');
  await rule.getByLabel('Enable for preview',{exact:true}).check();await rule.getByRole('button',{name:'Save rule',exact:true}).click();await expect(rule).not.toBeVisible();
  await page.getByRole('button',{name:'Preview rules on unclassified drives',exact:true}).click();await page.getByRole('button',{name:'Apply these classifications',exact:true}).click();
  await page.getByRole('button',{name:'Account & privacy',exact:true}).click();
  await context.clearCookies();await add(page,'Synthetic session-expiry drive','business');
  await nav(page,'Settings');await page.getByRole('button',{name:'Sync now',exact:true}).click();await expect(page.getByRole('alert')).toContainText('401');
  await login(page,ownerEmail);
  await nav(page,'Settings');await page.getByRole('button',{name:'Sync now',exact:true}).click();await expect(page.getByText('Up to date',{exact:true})).toBeVisible();
  await page.getByRole('button',{name:'Create one-day manager invitation',exact:true}).click();const token=await page.getByLabel('Share privately with your manager',{exact:true}).inputValue();
  const response=await page.request.post('/api/v1/auth/accept-invite',{data:{token,email:managerEmail,password}});expect(response.status()).toBe(201);
  await nav(page,'Reports');await page.getByRole('button',{name:'Create report snapshot',exact:true}).click();await expect(page.getByRole('button',{name:'Submit to manager',exact:true})).toBeVisible();
  const managerContext=await browser.newContext({viewport:{width:390,height:844}});const managerPage=await managerContext.newPage();await managerPage.goto('http://127.0.0.1:5173/');await login(managerPage,managerEmail);
  await expect(managerPage.getByRole('heading',{name:'No reports submitted yet.',exact:true})).toBeVisible();
  expect((await managerPage.request.get('http://127.0.0.1:5173/api/v1/records/trip')).status()).toBe(403);
  page.once('dialog',dialog=>dialog.accept());await page.getByRole('button',{name:'Submit to manager',exact:true}).click();
  await managerPage.getByRole('button',{name:'Refresh',exact:true}).click();await expect(managerPage.getByRole('button',{name:'Approve',exact:true})).toBeVisible();
  const shared=await managerPage.request.get('http://127.0.0.1:5173/api/v1/reports');const text=await shared.text();expect(text).not.toContain('PERSONAL-HOME');expect(text).not.toContain('PRIVATE-NOTE');
  managerPage.once('dialog',dialog=>dialog.accept('Approved synthetic business report'));await managerPage.getByRole('button',{name:'Approve',exact:true}).click();await expect(managerPage.getByText('approved',{exact:true})).toBeVisible();
  await managerPage.screenshot({path:artifact('browser-manager-mobile.png'),fullPage:true});
  await nav(page,'Home');await page.screenshot({path:artifact('browser-owner-desktop.png'),fullPage:true});
  await nav(page,'Drives');await page.getByRole('button',{name:'Classify PERSONAL-HOME-MUST-NOT-BE-SHARED as personal',exact:true}).click();
  await nav(page,'Settings');await page.getByRole('button',{name:'Sync now',exact:true}).click();await expect(page.getByText('Up to date',{exact:true})).toBeVisible();
  await nav(page,'Settings');await page.getByRole('button',{name:'Sign out & clear account cache',exact:true}).click();await login(page,managerEmail);
  await expect(page.getByRole('heading',{name:'Submitted reports',exact:true})).toBeVisible();expect(await page.content()).not.toContain('PERSONAL-HOME');
  expect(await page.getByRole('navigation',{name:'Main navigation'}).getByRole('button',{name:'Drives',exact:true}).count()).toBe(0);
  expect(await page.getByRole('button',{name:'Undo',exact:true}).count()).toBe(0);
  const cachedAPIs=await page.evaluate(async()=>{const urls:string[]=[];for(const key of await caches.keys())for(const request of await(await caches.open(key)).keys())if(new URL(request.url).pathname.startsWith('/api/'))urls.push(request.url);return urls;});expect(cachedAPIs).toEqual([]);
  await managerContext.close();
});


test('mobile road calculator selects places, calculates round trip and saves a map estimate',async({page,context})=>{
  await page.setViewportSize({width:390,height:844});
  // Synthetic fixture tiles: automated suites never fetch community map tiles.
  await context.route('https://tile.openstreetmap.org/**',route=>route.fulfill({status:200,contentType:'image/png',body:Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aL1sAAAAASUVORK5CYII=','base64')}));
  let searches=0,calculations=0;
  const origin={label:'Synthetic Library, Test City',lat:36.171,lon:-115.141},destination={label:'Synthetic Museum, Test City',lat:36.172,lon:-115.14};
  await page.route('**/api/v1/maps/search',route=>{searches++;const q=route.request().postDataJSON().query;return route.fulfill({json:{places:[q.includes('Library')?origin:destination]}});});
  await page.route('**/api/v1/maps/route',route=>{calculations++;expect(route.request().postDataJSON().round_trip).toBe(true);return route.fulfill({json:{distance_m:'3621.024',planned_route:{origin,destination,round_trip:true,provider:'OSRM / FOSSGIS',outbound_m:'1609.344',return_m:'2011.680',duration_s:400,geometry:[[-115.141,36.171],[-115.14,36.172],[-115.142,36.170],[-115.141,36.171]],calculated_at:'2026-12-12T12:00:00Z'},attribution:'Data © OpenStreetMap contributors'}});});
  await page.goto('/');await login(page,ownerEmail);
  await page.getByRole('button',{name:'Calculate road mileage',exact:true}).click();const dialog=page.getByRole('dialog',{name:'Calculate road mileage'});
  await dialog.getByRole('group',{name:'Leaving from'}).getByRole('textbox').fill('Library Test City');expect(searches).toBe(0);
  await dialog.getByRole('button',{name:'Search leaving from',exact:true}).click();await dialog.getByRole('button',{name:origin.label,exact:true}).click();
  await dialog.getByRole('group',{name:'Destination'}).getByRole('textbox').fill('Museum Test City');
  await dialog.getByRole('button',{name:'Search destination',exact:true}).click();await dialog.getByRole('button',{name:destination.label,exact:true}).click();
  await dialog.getByRole('checkbox',{name:/Round trip/}).check();await dialog.getByRole('button',{name:'Calculate road mileage',exact:true}).click();
  await expect(dialog.getByRole('heading',{name:'2.25 miles · round trip',exact:true})).toBeVisible();
  const map=page.frameLocator('iframe[title="Estimated road route map"]');await expect(map.locator('#map')).toHaveAttribute('data-route-ready','true');
  await expect(map.getByText('OpenStreetMap',{exact:true})).toBeVisible();
  await dialog.getByLabel('Classification',{exact:true}).selectOption('business');await dialog.getByLabel('Purpose',{exact:true}).fill('Synthetic map test');
  await page.screenshot({path:artifact('browser-mobile-road-calculator.png'),fullPage:true});
  await dialog.getByRole('button',{name:'Save estimated drive',exact:true}).click();await expect(dialog).not.toBeVisible();
  await nav(page,'Settings');await page.getByRole('button',{name:'Sync now',exact:true}).click();await expect(page.getByText('Up to date',{exact:true})).toBeVisible();
  const rows=await(await page.request.get('/api/v1/records/trip')).json();const record=rows.find((r:any)=>r.payload.purpose==='Synthetic map test');
  expect(record.payload.source).toBe('estimated');expect(record.payload.measured_m).toBe('0');expect(Number(record.payload.estimated_m)).toBeCloseTo(3621.024);expect(record.payload.planned_route.round_trip).toBe(true);
  await nav(page,'Drives');await page.getByRole('button').filter({hasText:origin.label}).first().click();
  const details=page.getByRole('dialog',{name:'Drive details'});await details.getByRole('button',{name:'Show route map',exact:true}).click();
  await expect(page.frameLocator('iframe[title="Estimated road route map"]').locator('#map')).toHaveAttribute('data-route-ready','true');
  expect(searches).toBe(2);expect(calculations).toBe(1);expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
});
