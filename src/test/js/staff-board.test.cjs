const {test}=require('node:test');
const assert=require('node:assert/strict');
const {readFileSync}=require('node:fs');
const {JSDOM}=require('jsdom');
const script=file=>readFileSync('src/main/resources/static/js/'+file+'.js','utf8');
const settle=()=>new Promise(resolve=>setTimeout(resolve,10));
const work={
    mine:[{key:'loans',group:'MANAGER',count:37,days:2,href:'/staff/offices/general-manager/queue'}],
    team:[{key:'loans',count:60,days:5,href:'/finance/loan-records?state=SUBMITTED'}],
    branches:[],shortcuts:[{key:'receipt',href:'/finance/vouchers/receipts/new'}],canFilter:true,updated:'2026-12-17T10:12:00+03:00'
};
const portfolio={updated:work.updated,today:'2026-12-17',outstanding:'1020.35',penalties:'0',personal:true};
async function fixture(t,balances=false,institution=false){
    const dom=new JSDOM(`<html lang="en"><body data-shell-loading="Loading"><main class="shell-main">
        <div class="staff-board-header"><div class="staff-board-branch"><label for="branch">Branch</label><select id="branch" data-staff-branch>
        <option value="/staff/dashboard">B1</option><option value="/staff/dashboard?all=true">All</option>
        <option value="/staff/dashboard?branch=B2">B2</option></select></div>
        <span data-staff-updated></span></div>
        <div data-staff-board data-context="" data-home-url="/staff/dashboard" data-branch-portfolio="${balances}" data-institution-portfolio="${institution}">
        <template data-staff-labels><span data-key="days">{n} days</span><span data-key="loans">Review loans</span>
        <span data-key="branchloans">Loan approvals</span><span data-key="stale">Stale</span><span data-key="receipt">Receipt</span></template>
        <div class="staff-read-only"><span data-institution-note></span><a data-switch-branch href="/staff/dashboard">Return</a></div><div data-refusal hidden></div>
        ${balances?'<section data-source="portfolio"><h2 class="erp-panel-title">Loans</h2><div data-region-status data-ui-loading-region></div><div data-region hidden><span data-money="total"></span><span data-personal></span><span data-penalties></span><span data-period></span></div></section>':''}
        <section data-source="work"><h2 class="erp-panel-title">Work</h2><div class="staff-switch"><button data-mode="mine"><span data-count="mine"></span></button>
        <button data-mode="team"><span data-count="team"></span></button></div>
        <div data-region-status data-ui-loading-region></div><div data-region hidden><div class="staff-row-heading"></div>
        <div data-work-list></div></div></section><section data-links hidden><h2 class="erp-panel-title" data-create></h2><h2 class="erp-panel-title" data-branches></h2><div data-link-list></div></section>
        </div></main></body></html>`,{url:'http://localhost/staff/dashboard',pretendToBeVisual:true,runScripts:'outside-only'});
    const w=dom.window,d=w.document,requests=[];
    t.after(()=>w.close());
    w.WorkspaceNavigation={denial:r=>r.status===403?'Missing permission':null,renderDenial:(el,message)=>el.textContent=message};
    w.fetch=(url,opts)=>new Promise((resolve,reject)=>requests.push({url,opts,resolve,reject}));
    w.eval(script('ui-loading'));w.eval(script('select-enhancer'));w.eval(script('staff-board'));await settle();
    const answer=async (data,i=-1)=>{requests.at(i).resolve({ok:true,json:async()=>data});await settle();};
    const choose=i=>{const select=d.querySelector('select');select.selectedIndex=i;select.dispatchEvent(new w.Event('change'));};
    return {w,d,requests,answer,choose,get:sel=>d.querySelector(sel)};
}
test('the staff page has no dependencies on charts or widget customization',()=>{
    const page=readFileSync('src/main/webapp/WEB-INF/jsp/staff/dashboard.jsp','utf8');
    assert.doesNotMatch(page,/dashboard-support|data-dashboard-board|data-dashboard-widget|data-movement|staff-bar/);
    assert.doesNotMatch(script('staff-board'),/DashboardCharts|localStorage|sessionStorage/);
});
test('separate queue counts and accessible branch label survive shell header placement',async t=>{
    const {get,requests,answer}=await fixture(t);
    assert.equal(requests.length,1);
    assert.ok(requests[0].opts.workspaceRead);
    assert.equal(requests[0].opts.cache,'no-store');
    assert.ok(get('.app-loading-spinner'));
    assert.equal(get('.neo-select-button .staff-branch-label').textContent,'Branch');
    assert.equal(get('.neo-select-button').getAttribute('aria-label'),'Branch B1');
    assert.equal(get('label[for=branch]').hidden,true);
    await answer(work);
    assert.equal(get('[data-count=mine]').textContent,'(37)');
    assert.equal(get('[data-work-list] a').pathname,'/staff/offices/general-manager/queue');
    get('[data-mode=team]').click();
    assert.equal(get('[data-count=team]').textContent,'(60)');
    assert.match(get('[data-work-list]').textContent,/Loan approvals60.*5 days/);
    assert.equal(get('[data-work-list] a').search,'?state=SUBMITTED');
    assert.equal(get('[data-shortcut]').pathname,'/finance/vouchers/receipts/new');
});
test('branch changes clear old results, cancel pending reads, and discard out of order replies',async t=>{
    const {w,get,requests,answer,choose}=await fixture(t,true,true);
    await answer(portfolio,0);await answer(work,1);
    assert.equal(get('[data-money=total]').textContent,'1,020.35');
    choose(1);
    assert.equal(w.location.search,'?all=true');
    assert.equal(get('[data-source=portfolio] [data-region]').hidden,true);
    assert.equal(get('[data-shortcut]'),null);
    assert.equal(get('[data-work-list]').textContent,'');
    choose(2);
    assert.equal(w.location.search,'?branch=B2');
    assert.ok(requests[2].opts.signal.aborted&&requests[3].opts.signal.aborted);
    assert.equal(requests[4].url,'/api/dashboard/staff/portfolio?branch=B2');
    assert.equal(requests[5].url,'/api/dashboard/staff/work?branch=B2');
    await answer({...portfolio,outstanding:'0.00'},4);
    await answer({...work,mine:[],team:[],shortcuts:[]},5);
    await answer(portfolio,2);await answer(work,3);
    assert.equal(get('[data-money=total]').textContent,'0');
    assert.equal(get('[data-shortcut]'),null);
    assert.equal(get('.neo-select-button').getAttribute('aria-label'),'Branch B2');
    get('a[data-switch-branch]').click();
    assert.equal(w.location.search,'');
    assert.equal(requests.length,8);
    assert.equal(requests[7].url,'/api/dashboard/staff/work');
    const popped=()=>new Promise(resolve=>w.addEventListener('popstate',resolve,{once:true}));
    const back=popped();w.history.back();await back;
    assert.equal(w.location.search,'?branch=B2');
    assert.equal(requests.length,10);
    assert.equal(get('select').selectedIndex,2);
    const forward=popped();w.history.forward();await forward;
    assert.equal(requests.length,12);
    assert.equal(w.location.search,'');
});
test('all branches without report access requests only scoped work',async t=>{
    const {get,requests,choose,answer}=await fixture(t,true);
    choose(1);
    assert.equal(requests.length,3);
    assert.equal(requests[2].url,'/api/dashboard/staff/work?all=true');
    assert.equal(get('[data-institution-note]').hidden,false);
    assert.equal(get('[data-source=portfolio]').hidden,true);
    await answer({...work,mine:[],shortcuts:[],branches:[{id:'B1',count:1}]});
    assert.equal(get('[data-link-list] a').search,'');
    assert.equal(get('[data-shortcut]'),null);
});
test('an explicit home branch restores personal work without a second navigation',async t=>{
    const {get,w,choose,requests}=await fixture(t,true);
    choose(2);
    w.history.replaceState(null,'','?branch=B1');
    w.dispatchEvent(new w.PopStateEvent('popstate'));
    assert.equal(get('select').selectedIndex,0);
    assert.equal(get('.staff-switch').hidden,false);
    assert.equal(requests.length,6);
    assert.equal(requests[4].url,'/api/dashboard/staff/portfolio');
    assert.equal(requests[5].url,'/api/dashboard/staff/work');
});
test('incomplete ledgers withdraw previous figures and never mask the authorized work queue',async t=>{
    const {get,d,w,answer}=await fixture(t,true);
    await answer(portfolio,0);await answer(work,1);
    d.dispatchEvent(new w.Event('visibilitychange'));
    await answer({...portfolio,missing:1,outstanding:null},2);
    assert.equal(get('[data-source=portfolio] [data-region]').hidden,true);
    assert.equal(get('[data-source=portfolio] [data-region-status]').hidden,false);
    assert.equal(get('[data-count=mine]').textContent,'(37)');
    assert.equal(get('[data-source=work] [data-region]').hidden,false);
});
test('each pending region spins until its own read settles, including background updates',async t=>{
    const {d,w,get,requests,answer,choose}=await fixture(t,true,true);
    const spinning=selector=>!!get(selector+' .app-loading-spinner');
    const balances='[data-source=portfolio]',tasks='[data-source=work]',links='[data-links]';
    assert.ok(spinning(balances)&&spinning(tasks));
    await answer(work,1);
    assert.ok(spinning(balances)&&!spinning(tasks));
    await answer(portfolio,0);
    assert.equal(get('.app-loading-spinner'),null);
    d.dispatchEvent(new w.Event('visibilitychange'));
    assert.ok(spinning(balances)&&spinning(tasks)&&spinning(links));
    assert.equal(get('.staff-refresh').getAttribute('aria-label'),'Loading');
    assert.equal(get('[data-money=total]').textContent,'1,020.35');
    assert.equal(get('[data-count=mine]').textContent,'(37)');
    requests[2].reject(new Error('offline'));
    await settle();
    assert.ok(!spinning(balances)&&spinning(tasks)&&spinning(links));
    choose(2);
    assert.equal(requests[3].opts.signal.aborted,true);
    assert.ok(spinning(balances)&&spinning(tasks)&&!spinning(links));
    requests[5].resolve({status:403});await settle();
    assert.equal(get('.app-loading-spinner'),null);
    assert.equal(get('[aria-busy=true]'),null);
});
test('offline updates retain same-scope counts, revocation hides actions and denials stop polling',async t=>{
    const {d,w,get,requests,answer}=await fixture(t);
    await answer(work);
    const poll=()=>d.dispatchEvent(new w.Event('visibilitychange'));
    poll();requests.at(-1).reject(new Error('offline'));await settle();
    assert.equal(get('[data-region-status]').textContent,'Stale');
    assert.equal(get('[data-count=mine]').textContent,'(37)');
    poll();await answer({...work,shortcuts:[],canFilter:false});
    assert.equal(get('[data-shortcut]'),null);
    assert.equal(get('.staff-board-branch').hidden,true);
    assert.equal(get('select').disabled,true);
    poll();requests.at(-1).resolve({status:403});await settle();
    assert.equal(get('[data-region]').hidden,true);
    assert.equal(get('[data-count=mine]').textContent,'');
    assert.equal(get('[data-refusal]').textContent,'Missing permission');
    poll();assert.equal(requests.length,4);
});
test('workspace exit cancels the read and ignores late content',async t=>{
    const {get,requests,answer}=await fixture(t);
    const region=get('[data-staff-board]');
    region.remove();await settle();
    assert.equal(requests[0].opts.signal.aborted,true);
    await answer(work);
    assert.equal(region.querySelector('[data-work-list]').textContent,'');
});
