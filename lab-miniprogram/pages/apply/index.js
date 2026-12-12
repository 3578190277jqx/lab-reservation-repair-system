const api = require('../../api/index'), ui = require('../../utils/ui'), session = require('../../utils/session')
const { availableRanges } = require('../../utils/reservation-schedule')
Page({
  data: { equipment: null, startDate: '', endDate: '', startClock: '09:00', endClock: '10:00', purpose: '', busy: false, error: '', submitErrorTitle: '', schedule: null, scheduleDate: '', scheduleLoading: false, scheduleError: '', available: [], selectedRange: '' },
  updateSelection() {
    const { startDate, endDate, startClock, endClock } = this.data
    const start = startDate + ' ' + startClock
    const end = endDate + ' ' + endClock
    this.setData({ selectedRange: ui.time(start + ':00') < ui.time(end + ':00') ? start + ' 至 ' + end : '' })
  },
  input(e) {
    ui.input.call(this, e)
    this.setData({ error: '', submitErrorTitle: '' })
    const field = e.currentTarget.dataset.field
    if (field !== 'purpose') this.updateSelection()
    if (field === 'startDate') {
      this.setData({ scheduleDate: e.detail.value })
      this.loadSchedule()
    }
  },
  onLoad(options) { this.formToken=session.read()&&session.read().token;this.id = options.id; const date = ui.dateNow(); this.setData({ startDate: date, endDate: date, scheduleDate: date }); this.updateSelection(); this.load() },
  onShow() { this.active=true;if(!session.requireStudent())return;if(session.read()&&session.read().token!==this.formToken)wx.switchTab({url:'/pages/equipment/index'});else if(this.submitted)wx.switchTab({url:'/pages/reservations/index'});else if(this.data.equipment)this.loadSchedule() },
  onHide(){this.active=false;this.scheduleSequence=(this.scheduleSequence||0)+1;this.setData({scheduleLoading:false})},
  onUnload(){this.active=false;this.unloaded=true;this.scheduleSequence=(this.scheduleSequence||0)+1},
  chooseScheduleDate(e) { this.setData({scheduleDate:e.detail.value});this.loadSchedule() },
  async loadSchedule() {
    const sequence = this.scheduleSequence = (this.scheduleSequence || 0) + 1
    const current = () => !this.unloaded && this.active && sequence === this.scheduleSequence
      && session.read() && session.read().token === this.formToken
    if (!current() || !this.id || !this.data.scheduleDate) return
    this.setData({scheduleLoading:true,scheduleError:'',schedule:null,available:[]})
    try {
      const schedule = await api.schedule({equipmentId:this.id,date:this.data.scheduleDate})
      if(!current())return
      if(!schedule || !Array.isArray(schedule.slots))throw new Error('占用时段返回格式错误')
      this.updateSelection()
      this.setData({schedule, available: availableRanges(schedule, this.data.scheduleDate)})
    } catch(e) { if(current() && e.code !== 'ERR_AUTH_CHANGED')this.setData({scheduleError:e.message || '占用时段加载失败'}) }
    finally { if(current())this.setData({scheduleLoading:false}) }
  },
  async load() {
    if (!session.requireStudent()) return
    try { const equipment=await api.equipmentDetail(this.id);if(!this.unloaded&&session.read()&&session.read().token===this.formToken){ this.setData({ equipment,error: '' });this.loadSchedule() } } catch (e) { if(!this.unloaded&&this.active)ui.error.call(this, e) }
  },
  async submit() {
    if (this.submitted || this.data.busy || !this.data.equipment || this.unloaded || !session.read() || session.read().token!==this.formToken) return
    const { startDate, endDate, startClock, endClock } = this.data
    const startTime = startDate + ' ' + startClock + ':00', endTime = endDate + ' ' + endClock + ':00'
    if (ui.time(startTime) <= Date.now() || ui.time(endTime) <= ui.time(startTime)) return this.setData({ error: '开始时间须晚于现在，结束时间须晚于开始时间（北京时间）' })
    const purpose = this.data.purpose.trim()
    if (!purpose) return this.setData({ error: '请填写预约用途' })
    this.setData({ busy: true, error: '', submitErrorTitle: '' })
    try { await api.apply({ equipmentId: this.id, startTime, endTime, purpose }); this.submitted=true;if(this.active&&!this.unloaded&&session.read()&&session.read().token===this.formToken){wx.switchTab({ url: '/pages/reservations/index' }); ui.success('申请已提交')} }
    catch (e) {
      if (!this.unloaded && this.active && session.read()?.token === this.formToken && e.code !== 'ERR_AUTH_CHANGED') {
        const conflict = e.code === 40901
        this.setData({
          submitErrorTitle: conflict ? '预约时段冲突' : '预约未提交',
          error: conflict
            ? '时段已被占用，正在刷新排期。请调整时间后再提交，已保留预约用途。'
            : (e.message || '提交失败，请重试') + '。已保留填写的时间和用途。',
        })
        if (conflict) {
          this.setData({ scheduleDate: startDate })
          await this.loadSchedule()
        }
      }
    } finally { if(!this.unloaded)this.setData({ busy: false }) }
  }
})
