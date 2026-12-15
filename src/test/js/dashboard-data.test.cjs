const {test}=require('node:test');const assert=require('node:assert/strict');const {readFileSync}=require('node:fs');const {JSDOM}=require('jsdom');
const source=readFileSync('src/main/resources/static/js/dashboard-data.js','utf8'),settle=()=>new Promise(resolve=>setTimeout(resolve,0));
const payload=n=>({activeUsers:n,activeSessions:n,pageViews:n,logins:n,timeline:[{label:'Today',total:n}],capturedAtLabel:'20/10/2026 12:00'});
async function setup(){const dom=new JSDOM('<template id="dashboard-labels" data-loading="Loading" data-load-error="Unable to refresh" data-logins="Logins"></template><section data-dashboard-source="usage" data-dashboard-url="/admin/dashboard/usage-activity"><select data-dashboard-range><option value="today">Today</option><option value="7d">Week</option></select><span data-dashboard-metric="activeUsers">—</span><span data-dashboard-metric="logins">—</span><span data-dashboard-metric="updated">—</span><div data-dashboard-data-status></div><button data-dashboard-retry hidden>Try again</button><div data-live-chart="timeline"></div></section>',{url:'http://localhost/admin/dashboard',runScripts:'outside-only',pretendToBeVisual:true});const w=dom.window,requests=[],charts=[];w.fetch=(url,options)=>new Promise((resolve,reject)=>requests.push({url,options,resolve,reject}));w.DashboardCharts={render:(root,data)=>charts.push(data),init(){}};w.eval(readFileSync('src/main/resources/static/js/ui-loading.js','utf8'));w.eval(source);await settle();return {dom,w,d:w.document,requests,charts};}
test('live widgets use existing authenticated endpoints and stale responses cannot replace a new range',async()=>{const {dom,w,d,requests,charts}=await setup();assert.equal(requests.length,1);assert.equal(requests[0].options.credentials,'same-origin');assert.equal(requests[0].options.cache,'no-store');const range=d.querySelector('select');range.value='7d';range.dispatchEvent(new w.Event('change'));assert.equal(requests[0].options.signal.aborted,true);requests[1].resolve({ok:true,redirected:false,json:async()=>payload(7)});await settle();requests[0].resolve({ok:true,redirected:false,json:async()=>payload(1)});await settle();assert.equal(d.querySelector('[data-dashboard-metric=activeUsers]').textContent,'7');assert.equal(charts.at(-1).series[0].values[0],7);assert.equal(new URL(requests[1].url).searchParams.get('range'),'7d');w.dispatchEvent(new w.Event('resize'));assert.equal(requests.length,2);dom.window.close();});
test('failure retains ready values, automatically retries and never replaces missing data with zero',async()=>{const {dom,w,d,requests}=await setup();requests[0].resolve({ok:true,redirected:false,json:async()=>payload(4)});await settle();d.dispatchEvent(new w.Event('visibilitychange'));requests[1].reject(Error('offline'));await settle();assert.equal(d.querySelector('[data-dashboard-retry]').hidden,false);assert.equal(d.querySelector('[data-dashboard-metric=activeUsers]').textContent,'4');assert.equal(d.querySelector('[data-dashboard-data-status]').textContent,'Unable to refresh');d.dispatchEvent(new w.Event('visibilitychange'));requests[2].resolve({ok:true,redirected:false,json:async()=>({...payload(9),activeUsers:null})});await settle();assert.equal(d.querySelector('[data-dashboard-metric=activeUsers]').textContent,'—');assert.equal(d.querySelector('[data-dashboard-data-status]').hidden,true);dom.window.close();});
test('removal and page exit cancel requests; restoring a visible widget retries without overlapping work',async()=>{const {dom,w,d,requests}=await setup(),root=d.querySelector('section');root.hidden=true;root.dispatchEvent(new w.Event('dashboard:visibility'));assert.equal(requests[0].options.signal.aborted,true);requests[0].resolve({ok:true,redirected:false,json:async()=>payload(1)});await settle();assert.equal(d.querySelector('[data-dashboard-metric=activeUsers]').textContent,'—');root.hidden=false;root.dispatchEvent(new w.Event('dashboard:visibility'));assert.equal(requests.length,2);w.dispatchEvent(new w.Event('pagehide'));assert.equal(requests[1].options.signal.aborted,true);assert.equal(root.hasAttribute('aria-busy'),false);dom.window.close();});

test('revoked access clears live figures and stops automatic retries',async()=>{
 const {dom,w,d,requests}=await setup();try{
  requests[0].resolve({ok:true,json:async()=>payload(4)});await settle();d.dispatchEvent(new w.Event('visibilitychange'));
  requests[1].resolve({ok:false,status:403});await settle();assert.equal(d.querySelector('[data-dashboard-metric=activeUsers]').textContent,'—');
  d.dispatchEvent(new w.Event('visibilitychange'));assert.equal(requests.length,2);assert.equal(d.querySelector('[data-dashboard-retry]').hidden,true);
 }finally{dom.window.close();}
});

test('a failed section retries locally without losing entered values or duplicating requests',async()=>{
 const {dom,w,d,requests}=await setup();try{
  const entry=d.createElement('input');entry.value='Keep this entry';d.querySelector('section').append(entry);
  requests[0].reject(Error('offline'));await settle();const retry=d.querySelector('[data-dashboard-retry]');assert.equal(retry.hidden,false);
  retry.click();assert.equal(retry.hidden,true);assert.equal(requests.length,2);assert.equal(entry.value,'Keep this entry');
  requests[1].resolve({ok:true,json:async()=>payload(8)});await settle();assert.equal(d.querySelector('[data-dashboard-metric=activeUsers]').textContent,'8');assert.equal(retry.hidden,true);assert.equal(d.querySelector('[data-dashboard-data-status]').hidden,true);assert.equal(entry.value,'Keep this entry');
 }finally{dom.window.close();}
});
test('changing the range marks old metrics pending until the new range arrives',async()=>{
 const {dom,w,d,requests}=await setup();try{
  requests[0].resolve({ok:true,json:async()=>payload(4)});await settle();const range=d.querySelector('select');range.value='7d';range.dispatchEvent(new w.Event('change'));
  assert.equal(d.querySelectorAll('.app-loading-spinner').length,3);requests[1].resolve({ok:true,json:async()=>payload(7)});await settle();
  assert.equal(d.querySelector('[data-dashboard-metric=activeUsers]').textContent,'7');assert.equal(d.querySelector('.app-loading-spinner'),null);
 }finally{dom.window.close();}
});


test('only initial metrics use spinners; background updates keep verified numbers visible',async()=>{
 const {dom,w,d,requests}=await setup();try{
  const spinners=[...d.querySelectorAll('.app-loading-spinner')];assert.equal(spinners.length,3);
  assert.equal(d.querySelector('[data-dashboard-metric=activeUsers] .app-loading-spinner').dataset.loadingSize,'small');
  assert.equal(d.querySelector('[data-live-chart] .app-loading-spinner').dataset.loadingSize,'large');
  d.querySelectorAll('.app-loading-status').forEach(status=>{assert.equal(status.textContent,'');assert.equal(status.getAttribute('aria-label'),'Loading');});
  assert.equal(d.querySelector('select').disabled,false);assert.equal(d.querySelector('[data-dashboard-refresh]'),null);
  requests[0].resolve({ok:true,json:async()=>payload(4)});await settle();assert.equal(d.querySelector('.app-loading-spinner'),null);
  d.dispatchEvent(new w.Event('visibilitychange'));assert.equal(d.querySelectorAll('.app-loading-spinner').length,0);
  requests[1].reject(Error('offline'));await settle();assert.equal(d.querySelector('.app-loading-spinner'),null);
  assert.equal(d.querySelector('[data-dashboard-metric=activeUsers]').textContent,'4');assert.equal(d.querySelector('[role=alert]').textContent,'Unable to refresh');
  d.dispatchEvent(new w.Event('visibilitychange'));assert.equal(d.querySelectorAll('.app-loading-spinner').length,0);
  w.dispatchEvent(new w.Event('pagehide'));assert.equal(d.querySelector('.app-loading-spinner'),null);assert.equal(d.querySelector('[data-dashboard-metric=activeUsers]').textContent,'4');
 }finally{dom.window.close();}
});

test('database widget distinguishes a pending first sample from a failed scan and recovers',async()=>{
 const {w,d,requests}=await setup();try{
  const root=d.querySelector('section'),metric=root.querySelector('[data-dashboard-metric]'),status=root.querySelector('[data-dashboard-data-status]');
  root.dataset.dashboardSource='database';
  metric.dataset.dashboardMetric='size';
  requests[0].resolve({ok:true,json:async()=>({pending:true,latest:null,history:[]})});await settle();
  assert.equal(status.getAttribute('role'),'status');assert.equal(status.textContent,'Loading');
  assert.equal(root.querySelector('button').hidden,true);assert.doesNotMatch(metric.textContent,/0 MB/);
  d.dispatchEvent(new w.Event('visibilitychange'));
  requests[1].resolve({ok:true,json:async()=>({pending:false,latest:null,history:[]})});await settle();
  assert.equal(status.getAttribute('role'),'alert');assert.equal(root.querySelector('button').hidden,false);
  root.querySelector('button').click();
  requests[2].resolve({ok:true,json:async()=>({pending:false,latest:{sizeMb:12.5},history:[]})});await settle();
  assert.equal(metric.textContent,'12.5 MB');assert.equal(status.hidden,true);
 }finally{w.close();}
});

test('same-value refreshes and restoring a ready widget retain its chart and metric nodes without spinners',async()=>{
 const {w,d,requests}=await setup();try{
  w.eval(readFileSync('src/main/resources/static/js/dashboard-charts.js','utf8'));
  requests[0].resolve({ok:true,json:async()=>payload(4)});await settle();
  const metric=d.querySelector('[data-dashboard-metric=activeUsers]'),text=metric.firstChild,chart=d.querySelector('[data-live-chart] svg'),legend=d.querySelector('.dashboard-chart-legend button');
  const root=d.querySelector('section');root.hidden=true;root.dispatchEvent(new w.Event('dashboard:visibility'));root.hidden=false;root.dispatchEvent(new w.Event('dashboard:visibility'));
  assert.equal(d.querySelector('.app-loading-spinner'),null);assert.equal(metric.textContent,'4');
  requests[1].resolve({ok:true,json:async()=>({...payload(4),capturedAtLabel:'20/10/2026 12:01'})});await settle();
  assert.equal(metric.firstChild,text);assert.equal(d.querySelector('[data-live-chart] svg'),chart);assert.equal(d.querySelector('.dashboard-chart-legend button'),legend);assert.equal(d.querySelector('[data-dashboard-metric=updated]').textContent,'20/10/2026 12:01');
 }finally{w.close();}
});
