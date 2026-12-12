const {test}=require('node:test'), assert=require('node:assert/strict')
let definition
const storage=new Map()
global.wx={getStorageSync:k=>storage.get(k),setStorageSync:(k,v)=>storage.set(k,v),removeStorageSync:k=>storage.delete(k)}
global.Page=d=>definition=d
const session=require('../utils/session'),api=require('../api/index')
require('../pages/apply/index')
const {networkMessage}=require('../utils/network-error')
function page(){session.save({token:'A',expiresIn:3600,user:{role:'student'}});return {...definition,active:true,formToken:'A',id:1,data:{...definition.data,scheduleDate:'2026-10-09'},setData(v){Object.assign(this.data,v)}}}
test('date switching ignores older schedule results',async()=>{
 const p=page(),pending=[];api.schedule=()=>new Promise(resolve=>pending.push(resolve))
 const first=p.loadSchedule();p.data.scheduleDate='2026-10-10';const second=p.loadSchedule()
 pending[1]({date:'2026-10-10',slots:[]});await second
 pending[0]({date:'2026-10-09',slots:[]});await first
 assert.equal(p.data.schedule.date,'2026-10-10');assert.equal(p.data.scheduleLoading,false)
})
test('unload or account switch discards schedule result',async()=>{
 for(const action of ['unload','account']){const p=page();let resolve;api.schedule=()=>new Promise(r=>resolve=r);const task=p.loadSchedule()
 if(action==='unload')p.onUnload();else session.save({token:'B',expiresIn:3600,user:{role:'student'}})
 resolve({slots:[]});await task;assert.equal(p.data.schedule,null)}
})
test('network failures explain domain timeout TLS and offline without echoing raw input',()=>{
 assert.match(networkMessage({errMsg:'request:fail url not in domain list'},'fallback'),/域名/)
 assert.match(networkMessage({errMsg:'request:fail timeout'},'fallback'),/超时/)
 assert.match(networkMessage({errMsg:'request:fail SSL handshake'},'fallback'),/证书/)
 assert.match(networkMessage({errMsg:'request:fail network is down'},'fallback'),/断开/)
 assert.equal(networkMessage({errMsg:'secret-token=123'},'fallback'),'fallback')
})

test('future gaps separate occupied and selected ranges; incomplete data is not treated as free', async () => {
  const p = page()
  const date = '2099-01-01'
  p.setData({ scheduleDate: date, startDate: date, endDate: date })
  const slots = [{ startTime: date + ' 10:00:00', endTime: date + ' 11:00:00', status: 0 }]
  api.schedule = async () => ({ bookable: true, slots })
  await p.loadSchedule()
  assert.deepEqual(p.data.available, [
    { start: '00:00', end: '10:00' },
    { start: '11:00', end: '24:00' },
  ])
  assert.equal(p.data.selectedRange, date + ' 09:00 至 ' + date + ' 10:00')
  api.schedule = async () => ({ bookable: true, truncated: true, slots })
  await p.loadSchedule()
  assert.deepEqual(p.data.available, [])
})

test('submission conflict preserves the form and refreshes schedule', async () => {
  const p = page()
  const date = '2099-01-01'
  let queried
  p.setData({ equipment: { id: 1 }, purpose: '课程实验', startDate: date, endDate: date })
  api.apply = async () => { throw Object.assign(new Error('预约时段已被占用'), { code: 40901 }) }
  api.schedule = async (params) => {
    queried = params.date
    return { bookable: true, slots: [] }
  }
  await p.submit()
  assert.equal(queried, date)
  assert.equal(p.data.purpose, '课程实验')
  assert.equal(p.data.startClock, '09:00')
  assert.equal(p.data.submitErrorTitle, '预约时段冲突')
  assert.equal(p.data.busy, false)
})
