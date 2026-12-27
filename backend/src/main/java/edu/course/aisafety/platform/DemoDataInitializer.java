package edu.course.aisafety.platform;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 协调本地演示数据初始化，并保证初始化步骤处于同一事务中。 */
@Component
class DemoDataInitializer implements CommandLineRunner {
    private final Store store;
    private final EventSeedInitializer events;
    private final CommunitySeedInitializer community;
    @Value("${ADMIN_PASSWORD:LocalDemo2026!}") String adminPassword;

    DemoDataInitializer(Store store,EventSeedInitializer events,CommunitySeedInitializer community){
        this.store=store;
        this.events=events;
        this.community=community;
    }

    @Override @Transactional public void run(String... args)throws Exception {
        ensureColumns();
        ensureAdmin();
        events.importMissingEvents();
        events.importReadings();
        community.removeDuplicateDemoComments();
        if(store.count("select count(*) from app_user where username='demo-community-1'")==0){
            events.enrichExistingEvents();
            community.seed();
        }
        events.applyTranslations();
    }

    /** 兼容旧库：补头像列、删除已废弃的帖子分类列与历史标签值（标签仅属于事件）。 */
    private void ensureColumns(){
        long avatar=store.count("select count(*) from information_schema.columns where table_schema=database() and table_name='app_user' and column_name='avatar'");
        if(avatar==0) store.db.execute("alter table app_user add column avatar varchar(20) null");
        long cat=store.count("select count(*) from information_schema.columns where table_schema=database() and table_name='contribution' and column_name='category'");
        if(cat>0) store.db.execute("alter table contribution drop column category");
        long legacy=store.count("select count(*) from information_schema.columns where table_schema=database() and table_name='contribution' and column_name='labels'");
        if(legacy>0) store.db.execute("update contribution set labels=null where labels is not null");
    }

    private void ensureAdmin(){
        if(store.count("select count(*) from app_user where username='admin'")==0)
            store.insert("insert into app_user(username,email,nickname,password_hash,role) values(?,?,?,?,?)",
                "admin","admin@local.invalid","平台管理员",Sessions.bcrypt.encode(adminPassword),"ADMIN");
    }
}
