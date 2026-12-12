package com.lab;

import com.fasterxml.jackson.databind.JsonNode;
import com.lab.utils.PasswordUtils;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntFunction;
import static org.junit.jupiter.api.Assertions.*;

/** 仅在独立新库和专用 Redis 实例上显式运行。真实 HTTP、Sa-Token、Redisson 和 MySQL。 */
@EnabledIfEnvironmentVariable(named="LAB_REAL_HTTP_TEST",matches="true")
@EnabledIfEnvironmentVariable(named="MYSQL_DATABASE",matches="labit[a-f0-9]{12}")
@EnabledIfEnvironmentVariable(named="REDIS_PORT",matches="16389")
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
    "server.address=127.0.0.1","spring.redis.host=127.0.0.1","spring.redis.port=16389",
    "spring.datasource.url=jdbc:mysql://127.0.0.1:3306/${MYSQL_DATABASE}?connectionTimeZone=GMT%2B08:00&forceConnectionTimeZoneToSession=true&useSSL=false&allowPublicKeyRetrieval=true",
    "spring.datasource.username=${MYSQL_DATABASE}","app.reservation.scheduling-enabled=${LAB_TWIN:false}",
    "app.reservation.pending-delay-ms=1000","app.reservation.scan-delay-ms=1000","app.reservation.scan-initial-delay-ms=500",
    "app.schema.adopt-existing=false","app.recovery.email-enabled=false","BAIDU_AI_ENABLED=false",
    "QWEN_AI_ENABLED=false","ASSISTANT_ENABLED=false","DOCS_ENABLED=false"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReservationRepairHttpIT {
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;
    @Autowired org.springframework.data.redis.core.StringRedisTemplate redis;
    @Autowired com.lab.service.FaultNotificationDelivery delivery;
    @Autowired com.lab.service.ReservationService reservations;
    private final List<String> students=new ArrayList<>();
    private String manager;
    private final LocalDateTime base=LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1).atTime(9,0);
    private final DateTimeFormatter fmt=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @BeforeAll void prepare() {
        assertEquals(System.getenv("MYSQL_DATABASE"),db.queryForObject("SELECT DATABASE()",String.class));
        assertEquals(0,count("SELECT COUNT(*) FROM user"));
        String password=UUID.randomUUID().toString(), hash=PasswordUtils.encode(password);
        for(int i=0;i<=8;i++){
            String name=System.getenv("MYSQL_DATABASE")+i;
            db.update("INSERT INTO user(id,username,password,real_name,role) VALUES(?,?,?,?,?)",
                i+1,name,hash,"测试"+i,i==0?"lab_admin":"student");
            String token=ok(post(null,"/user/login","username",name,"password",password)).path("token").asText();
            assertFalse(token.isEmpty());
            if(i==0) manager=token; else students.add(token);
        }
        db.update("INSERT INTO lab(id,lab_code,name,location,admin_id) VALUES(1,'IT','测试实验室','测试楼',1)");
        for(int i=1;i<=8;i++) db.update("INSERT INTO equipment(id,lab_id,equipment_code,name) VALUES(?,1,?,?)",i,"IT"+i,"仪器"+i);
    }

    private int count(String sql){return db.queryForObject(sql,Integer.class);}
    private JsonNode get(String token,String path){
        HttpHeaders headers=new HttpHeaders();
        headers.setBearerAuth(token);
        return ok(http.exchange(path,HttpMethod.GET,new HttpEntity<Void>(headers),JsonNode.class).getBody());
    }
    private JsonNode post(String token,String path,Object... args){
        HttpHeaders headers=new HttpHeaders();
        if(token!=null) headers.setBearerAuth(token);
        Map<String,Object> body=new HashMap<>();
        for(int i=0;i<args.length;i+=2) body.put((String)args[i],args[i+1]);
        ResponseEntity<JsonNode> res=http.postForEntity(path,new HttpEntity<>(body,headers),JsonNode.class);
        JsonNode result=res.getBody();
        assertNotNull(result,path);
        assertTrue(result.has("code"),path+" HTTP "+res.getStatusCodeValue());
        if(result.path("code").asInt()==40901) assertEquals(409,res.getStatusCodeValue());
        return result;
    }
    private JsonNode ok(JsonNode result){
        assertEquals(200,result.path("code").asInt(),result.path("message").asText());
        return result.path("data");
    }
    private JsonNode apply(int student,int device,int from,int to){
        return post(students.get(student),"/reservation/apply","equipmentId",device,
            "startTime",base.plusMinutes(from).format(fmt),"endTime",base.plusMinutes(to).format(fmt),"purpose","联调");
    }
    private List<Integer> race(int n,IntFunction<JsonNode> request) throws Exception {
        ExecutorService pool=Executors.newFixedThreadPool(n);
        CyclicBarrier barrier=new CyclicBarrier(n);
        List<Future<Integer>> jobs=new ArrayList<>();
        try{
            for(int i=0;i<n;i++){
                final int index=i;
                jobs.add(pool.submit(()->{barrier.await(10,TimeUnit.SECONDS);return request.apply(index).path("code").asInt();}));
            }
            List<Integer> codes=new ArrayList<>();
            for(Future<Integer> job:jobs) codes.add(job.get(25,TimeUnit.SECONDS));
            Collections.sort(codes);
            System.out.println("IT_RESULT "+codes);
            return codes;
        } finally {pool.shutdownNow();}
    }

    @Test void simultaneousBookingAndBoundaries() throws Exception {
        for(int round=0;round<3;round++){
            final int start=round*120;
            assertEquals(Arrays.asList(200,40901,40901,40901,40901,40901,40901,40901),
                race(8,i->apply(i,1,start,start+60)));
        }
        assertEquals(3,count("SELECT COUNT(*) FROM reservation WHERE equipment_id=1"));
        for(int[] range:new int[][]{{-1,1},{1,59},{-10,70},{59,61}})
            assertEquals(40901,apply(0,1,range[0],range[1]).path("code").asInt());
        ok(apply(1,1,-60,0));
        ok(apply(2,1,60,120));
        assertEquals(Arrays.asList(200,200),race(2,i->apply(i,2+i,0,60)));
    }

    @Test void overnightSlotsReleaseOnCancel(){
        long id=ok(apply(3,8,870,930)).path("id").asLong();
        String path="/reservation/schedule?equipmentId=8&date=";
        for(int day=0;day<2;day++){
            JsonNode slots=get(students.get(4),path+base.toLocalDate().plusDays(day)).path("slots");
            assertEquals(1,slots.size());
            assertEquals(base.plusMinutes(870).format(fmt),slots.get(0).path("startTime").asText());
            assertFalse(slots.get(0).has("studentId"));
            assertFalse(slots.get(0).has("purpose"));
        }
        assertEquals(40901,apply(4,8,900,950).path("code").asInt());
        ok(post(students.get(3),"/reservation/cancel","reservationId",id,"reason","改期"));
        assertEquals(0,get(students.get(4),path+base.toLocalDate()).path("slots").size());
        ok(apply(4,8,870,930));
    }

    private long report(int device){
        return ok(post(students.get(0),"/repair/submit","equipmentId",device,"description","无法开机","analyzeImage",false)).path("id").asLong();
    }
    private JsonNode change(long id,String action){
        if(!"complete".equals(action)) return post(manager,"/repair/"+action,"repairOrderId",id,"content","测试维修");
        return post(manager,"/repair/"+action,"repairOrderId",id,"content","测试维修","repairCost",0);
    }
    @Test void repairLifecycle() throws Exception {
        long approved=ok(apply(0,4,0,60)).path("id").asLong();
        ok(post(manager,"/reservation/audit","reservationId",approved,"approved",true));
        assertEquals(40901,apply(1,4,20,40).path("code").asInt());
        ok(apply(1,4,60,120));
        long id=report(4);
        assertEquals(2,count("SELECT COUNT(*) FROM reservation WHERE equipment_id=4 AND status IN(0,1)"));
        assertEquals(40902,change(id,"complete").path("code").asInt());
        assertEquals(Arrays.asList(200,40902),race(2,i->change(id,"accept")));
        assertEquals(2,count("SELECT status FROM equipment WHERE id=4"));
        assertEquals(2,count("SELECT COUNT(*) FROM reservation WHERE equipment_id=4 AND status=3 AND cancel_reason IS NOT NULL"));
        assertEquals(2,count("SELECT COUNT(*) FROM fault_notification_outbox WHERE equipment_id=4"));
        String schedule="/reservation/schedule?equipmentId=4&date="+base.toLocalDate();
        assertFalse(get(students.get(2),schedule).get("bookable").asBoolean());
        assertEquals(409,apply(2,4,120,180).path("code").asInt());
        ok(change(id,"start"));ok(change(id,"complete"));
        assertEquals(0,count("SELECT status FROM equipment WHERE id=4"));
        assertEquals(Arrays.asList(0,1,2,3),db.queryForList("SELECT to_status FROM repair_record WHERE repair_order_id=? ORDER BY id",Integer.class,id));
        assertTrue(get(students.get(2),schedule).get("bookable").asBoolean());
        ok(apply(3,4,0,60));
    }

    @Test void acceptRacingWithApplicationNeverLeavesLiveBooking() throws Exception {
        long id=report(6);
        List<Integer> results=race(2,i->i==0?change(id,"accept"):apply(0,6,0,60));
        assertTrue(results.equals(Arrays.asList(200,200))||results.equals(Arrays.asList(200,409)));
        assertEquals(2,count("SELECT status FROM equipment WHERE id=6"));
        assertEquals(0,count("SELECT COUNT(*) FROM reservation WHERE equipment_id=6 AND status IN(0,1)"));
        int created=Collections.frequency(results,200)-1;
        assertEquals(created,count("SELECT COUNT(*) FROM reservation WHERE equipment_id=6 AND status=3"));
        assertEquals(created,count("SELECT COUNT(*) FROM fault_notification_outbox WHERE equipment_id=6"));
    }

    @Test void interruptedUsageAndRollbackOnRecordFailure(){
        // 仅在随机测试库将已通过的预约移动到签到窗口，签到与工单处理均走 HTTP。
        long reservation=ok(apply(2,7,0,60)).path("id").asLong();
        ok(post(manager,"/reservation/audit","reservationId",reservation,"approved",true));
        db.update("UPDATE reservation SET start_time=NOW()-INTERVAL 1 MINUTE,end_time=NOW()+INTERVAL 1 HOUR WHERE id=?",reservation);
        ok(post(students.get(2),"/reservation/sign-in","reservationId",reservation));
        long id=report(7);
        // 对此工单制造维修记录写入失败，验证事务最后一步失败时所有副作用一起回滚。
        db.execute("ALTER TABLE repair_record ADD CONSTRAINT it_record_failure CHECK (repair_order_id<>"+id+" OR to_status<>1)");
        try {
            assertEquals(500,change(id,"accept").path("code").asInt());
            assertEquals(0,count("SELECT status FROM repair_order WHERE id="+id));
            assertEquals(1,count("SELECT status FROM equipment WHERE id=7"));
            assertEquals(1,count("SELECT status FROM reservation WHERE id="+reservation));
            assertEquals(1,count("SELECT COUNT(*) FROM usage_log WHERE end_time IS NULL AND reservation_id="+reservation));
            assertEquals(0,count("SELECT COUNT(*) FROM fault_notification_outbox WHERE equipment_id=7"));
        } finally {
            db.execute("ALTER TABLE repair_record DROP CHECK it_record_failure");
        }
        ok(change(id,"accept"));
        assertEquals(1,count("SELECT COUNT(*) FROM usage_log WHERE end_time IS NOT NULL AND reservation_id="+reservation));
        assertEquals(3,count("SELECT status FROM reservation WHERE id="+reservation));
        assertEquals(1,count("SELECT COUNT(*) FROM fault_notification_outbox WHERE equipment_id=7"));
        delivery.publishDue();
        delivery.publishDue();
        long event=db.queryForObject("SELECT id FROM fault_notification_outbox WHERE equipment_id=7 AND delivery_status=1 AND attempts=1",Long.class);
        JsonNode mine=get(students.get(2),"/notification/my").path("records");
        assertEquals(1,mine.size());
        assertEquals(event,mine.get(0).path("id").asLong());
        assertFalse(mine.get(0).has("studentPhone"));
        assertEquals(0,get(students.get(3),"/notification/my").path("records").size());
        String path="/notification/"+event+"/confirm";
        assertEquals(404,post(students.get(3),path).path("code").asInt());
        ok(post(students.get(2),path));
        ok(post(students.get(2),path));
        assertEquals(1,count("SELECT COUNT(*) FROM fault_notification_outbox WHERE equipment_id=7 AND confirmed_at IS NOT NULL AND ABS(TIMESTAMPDIFF(SECOND,created_at,NOW()))<60 AND ABS(TIMESTAMPDIFF(SECOND,confirmed_at,NOW()))<60"));
    }

    @Test @EnabledIfEnvironmentVariable(named="LAB_TWIN",matches="true")
    void twoServersAndAutomaticMaintenance() throws Exception {
        db.update("INSERT INTO equipment(id,lab_id,equipment_code,name) VALUES(9,1,'T9','双实例')");
        // 专用测试 Redis 中同一批固定 ID 可能来自上一轮，清除测试用户的缓存后再验证回填。
        redis.delete("reservation:blacklist:10");
        try(SecondBackend second=new SecondBackend()){
            String other=second.address();
            for(int r=0;r<3;r++){
                final int offset=60*r;
                assertEquals(Arrays.asList(200,40901,40901,40901,40901,40901,40901,40901),
                    race(8,i->post(students.get(i),(i%2==0?other:"")+"/reservation/apply","equipmentId",9,
                        "startTime",base.plusMinutes(offset).format(fmt),"endTime",base.plusMinutes(offset+60).format(fmt),"purpose","跨实例抢约")));
            }
            assertEquals(3,count("SELECT COUNT(*) FROM reservation WHERE equipment_id=9"));
            long id=report(9);
            assertEquals(Arrays.asList(200,40902),race(2,i->post(manager,(i==0?other:"")+"/repair/accept","repairOrderId",id)));
            assertEquals(3,count("SELECT COUNT(*) FROM fault_notification_outbox WHERE equipment_id=9"));
            assertEquals(3,count("SELECT COUNT(*) FROM reservation WHERE equipment_id=9 AND status=3"));
            db.update("INSERT INTO user(id,username,password,real_name) SELECT 10,'twin_user',password,'超时测试' FROM user WHERE id=2");
            for(int i=10;i<=13;i++) db.update("INSERT INTO equipment(id,lab_id,equipment_code,name,status) VALUES(?,1,?,'超时设备',?)",i,"T"+i,i==10?0:1);
            long begin=System.nanoTime();
            db.update("INSERT INTO reservation(student_id,equipment_id,status,start_time,end_time,sign_in_time) VALUES "+
                "(10,10,0,NOW()-INTERVAL 1 MINUTE,NOW()+INTERVAL 1 HOUR,NULL),"+
                "(10,11,1,NOW()-INTERVAL 33 MINUTE,NOW()+INTERVAL 1 HOUR,NULL),"+
                "(10,12,1,NOW()-INTERVAL 40 MINUTE,NOW()+INTERVAL 1 HOUR,NULL),"+
                "(10,13,1,NOW()-INTERVAL 1 HOUR,NOW()+INTERVAL 2 SECOND,NOW()-INTERVAL 55 MINUTE)");
            db.update("INSERT INTO usage_log(reservation_id,start_time) SELECT id,sign_in_time FROM reservation WHERE equipment_id=13");
            for(int i=0;i<100;i++){
                if(count("SELECT COUNT(*) FROM reservation WHERE student_id=10 AND status IN(4,5)")==3 &&
                   count("SELECT COUNT(*) FROM equipment WHERE id BETWEEN 11 AND 13 AND status=0")==3 &&
                   count("SELECT COUNT(*) FROM usage_log u JOIN reservation r ON r.id=u.reservation_id WHERE r.equipment_id=13 AND u.end_time=r.end_time")==1) break;
                Thread.sleep(100);
            }
            System.out.println("TWIN_MAINTENANCE_MS="+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-begin));
            assertEquals(5,count("SELECT status FROM reservation WHERE equipment_id=10"));
            assertTrue(redis.opsForSet().isMember("reservation:blacklist:10","10"));
            long ttl=redis.getExpire("reservation:blacklist:10",TimeUnit.SECONDS);
            assertTrue(ttl>2591900 && ttl<=2592000);
            assertEquals(2,count("SELECT COUNT(*) FROM reservation WHERE student_id=10 AND status=4"));
            assertEquals(1,count("SELECT COUNT(*) FROM blacklist WHERE student_id=10 AND no_show_count=2 AND TIMESTAMPDIFF(DAY,start_time,expire_time)=30"));
            assertEquals(3,count("SELECT COUNT(*) FROM equipment WHERE id BETWEEN 11 AND 13 AND status=0"));
            assertEquals(1,count("SELECT COUNT(*) FROM usage_log u JOIN reservation r ON r.id=u.reservation_id WHERE r.equipment_id=13 AND u.end_time=r.end_time"));
        }
        // 第二 JVM 完整退出后，第一实例仍应能释放同一设备的新超时申请。
        db.update("INSERT INTO reservation(student_id,equipment_id,status,start_time,end_time) VALUES(2,10,0,NOW()-INTERVAL 1 MINUTE,NOW()+INTERVAL 1 HOUR)");
        for(int i=0;i<100 && count("SELECT COUNT(*) FROM reservation WHERE equipment_id=10 AND status=5")<2;i++)
            Thread.sleep(100);
        assertEquals(2,count("SELECT COUNT(*) FROM reservation WHERE equipment_id=10 AND status=5"));
        ok(apply(0,10,0,30));
        System.out.println("TWIN_SURVIVOR_OK");
    }

    @Test void historicalStatistics(){
        LocalDate day=base.toLocalDate().minusDays(3);
        String query="?labId=20&startDate="+day+"&endDate="+day;
        db.update("INSERT INTO lab(id,lab_code,name,location,admin_id) VALUES(20,'STAT','统计','测试楼',1)");
        db.update("INSERT INTO equipment(id,lab_id,equipment_code,name,create_time) VALUES(20,20,'STAT','统计仪器',?)",day.minusDays(2).atStartOfDay());
        for(int status=0;status<=5;status++){
            LocalDateTime start=status==0?base:day.atTime(2+status*2,0);
            db.update("INSERT INTO reservation(student_id,equipment_id,status,start_time,end_time,apply_time,sign_in_time) VALUES(2,20,?,?,?,?,?)",
                status,start,start.plusHours(1),day.atStartOfDay(),status==1?start:null);
        }
        // 排除逻辑删除、窗口外和管理范围以外的数据。
        db.update("INSERT INTO reservation(student_id,equipment_id,status,start_time,end_time,apply_time,deleted) VALUES(2,20,2,?,?,?,1),(2,20,2,?,?,?,0)",
            base,base.plusHours(1),day.atStartOfDay(),base,base.plusHours(1),day.plusDays(1).atStartOfDay());
        db.update("INSERT INTO lab(id,lab_code,name,location) VALUES(21,'OTHER','其他实验室','其他楼')");
        db.update("INSERT INTO equipment(id,lab_id,equipment_code,name) VALUES(21,21,'OTHER','范围外')");
        assertEquals(2,get(manager,"/stats/overview").get("labCount").asInt());
        HttpHeaders headers=new HttpHeaders();
        headers.setBearerAuth(manager);
        assertEquals(403,http.exchange("/stats/overview?labId=21",HttpMethod.GET,new HttpEntity<Void>(headers),JsonNode.class).getStatusCodeValue());
        db.update("INSERT INTO usage_log(reservation_id,start_time,end_time) SELECT id,start_time,IF(status=3,start_time+INTERVAL 30 MINUTE,end_time) FROM reservation WHERE equipment_id=20 AND status IN(1,3)");
        for(int i=0;i<4;i++)db.update("INSERT INTO repair_order(order_no,equipment_id,reporter_id,description,status,create_time) VALUES(?,20,2,'统计',?,?)","STAT"+i,i,day.atTime(10,0));
        JsonNode overview=get(manager,"/stats/overview"+query);
        assertEquals(6,overview.get("reservationCount").asInt());
        assertEquals(1,overview.get("expiredReservationCount").asInt());
        assertEquals(3,overview.get("openRepairOrderCount").asInt());
        assertEquals(1.5,overview.get("usedHours").asDouble());
        assertEquals(6.25,overview.get("equipmentUsageRate").asDouble());
        JsonNode trend=get(manager,"/stats/reservation-trend"+query).get("series");
        assertEquals(7,trend.size());
        for(int i=0;i<7;i++)assertEquals(i==0?6:1,trend.get(i).get("data").get(0).asInt());
        JsonNode ranking=get(manager,"/stats/lab-ranking"+query).get("items").get(0);
        assertEquals(6,ranking.get("reservationCount").asInt());
        assertEquals(6.25,ranking.get("usageRate").asDouble());
        assertEquals(6.25,get(manager,"/stats/equipment-usage"+query).get("items").get(0).get("usageRate").asDouble());
        JsonNode repairs=get(manager,"/stats/repair-status"+query).get("data");
        assertEquals(4,repairs.size());
        for(JsonNode item:repairs)assertEquals(1,item.get("value").asInt());
    }

    @Test void duePendingMustNotGenerateFaultCancellation(){
        db.update("INSERT INTO reservation(student_id,equipment_id,start_time,end_time,status) VALUES(2,5,NOW()-INTERVAL 1 MINUTE,NOW()+INTERVAL 1 HOUR,0)");
        ok(change(report(5),"accept"));
        assertEquals(0,count("SELECT COUNT(*) FROM fault_notification_outbox WHERE equipment_id=5"));
        assertEquals(0,count("SELECT COUNT(*) FROM reservation WHERE equipment_id=5 AND status=3"));
        reservations.processPendingExpiry(db.queryForObject("SELECT id FROM reservation WHERE equipment_id=5",Long.class));
        assertEquals(5,count("SELECT status FROM reservation WHERE equipment_id=5"));
        assertEquals(0,count("SELECT COUNT(*) FROM blacklist WHERE student_id=2"));
    }
}
