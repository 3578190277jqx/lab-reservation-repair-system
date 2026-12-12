const api=require('../../api/index'),session=require('../../utils/session'),ui=require('../../utils/ui')
Page({
 data:{rows:[],busy:false,error:''},
 onShow(){
  this.active=true
  this.setData({rows:[],error:'',busy:false})
  if(!session.requireLogin())return
  if(!session.manager())return wx.switchTab({url:'/pages/equipment/index'})
  return this.load()
 },
 onHide(){this.active=false;this.version=(this.version||0)+1;this.setData({rows:[],busy:false})},
 onUnload(){this.active=false;this.version=(this.version||0)+1},
 async load(){
  if(!this.active||this.data.busy||!session.requireLogin()||!session.manager())return
  const {token,user}=session.read()
  const version=this.version=(this.version||0)+1
  const current=()=>{
   const owner=session.read()
   return this.active&&this.version===version&&owner&&owner.token===token&&owner.user.role===user.role&&owner.user.id===user.id
  }
  this.setData({busy:true,error:'',rows:[]})
  try{
   const s=await api.overview()
   if(!current())return
   const valid=value=>Number.isSafeInteger(value)&&value>=0||typeof value==='string'&&/^\d+$/.test(value)&&Number.isSafeInteger(Number(value))
   const names={labCount:'实验室数量',equipmentCount:'设备总数',availableEquipmentCount:'可用设备',reservedEquipmentCount:'已预约设备',repairingEquipmentCount:'维修中设备',reservationCount:'最近30天预约',pendingReservationCount:'最近30天待审核预约',repairOrderCount:'最近30天工单',openRepairOrderCount:'最近30天未完成工单',completedRepairOrderCount:'近30天创建且已完成工单'}
   // 旧服务不提供此字段时隐藏，避免把缺失数据显示成0。
   if(valid(s.expiredReservationCount))names.expiredReservationCount='最近30天审核超时预约'
   this.setData({rows:Object.keys(names).map(k=>({name:names[k],value:valid(s[k])?s[k]:'—'}))})
  }catch(e){if(current())ui.error.call(this,e)}finally{if(current())this.setData({busy:false})}
 }
})
