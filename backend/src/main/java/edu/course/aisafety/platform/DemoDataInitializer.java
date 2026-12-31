package edu.course.aisafety.platform;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 先同步表结构，再导入种子数据。MySQL 的 DDL 会隐式提交，不能依赖外层事务回滚结构变更。 */
@Component
class DemoDataInitializer implements CommandLineRunner {
    private final Store store;
    private final EventSeedInitializer events;
    private final CommunitySeedInitializer community;
    private final PlatformCache cache;
    @Value("${ADMIN_PASSWORD:LocalDemo2026!}") String adminPassword;

    DemoDataInitializer(Store store,EventSeedInitializer events,CommunitySeedInitializer community,PlatformCache cache){
        this.store=store;
        this.events=events;
        this.community=community;
        this.cache=cache;
    }

    @Override @Transactional public void run(String... args)throws Exception {
        ensureColumns();
        migrateDeactivatedAccounts();
        runSeedIfNeeded();
    }

    private void migrateDeactivatedAccounts(){
        if(metaDone("account_deactivation_migrated")) return;
        // 旧版注销会同时改写用户名、邮箱和昵称。三项必须与本行匹配，避免误判同名用户。
        // 误启用的匿名记录也要禁用。迁移与标记同事务提交，后续启动直接读取显式状态。
        store.db.update("""
            update app_user set deactivated=true,enabled=false,generation=generation+1
            where role='USER' and deactivated=false and generation>0
              and username=concat('deleted_',id) and email=concat('deleted_',id,'@local.invalid')
              and nickname='已注销用户' and avatar is null
            """);
        setMeta("account_deactivation_migrated");
    }

    /** 纯 DML 的种子初始化与标记判断（不含 DDL），便于事务内回归测试验证“删除不复活”。 */
    @Transactional void runSeedIfNeeded()throws Exception {
        ensureAdmin();
        // 种子只在全新空库首次启动时导入；用 app_meta 标记记录初始化状态，
        // 避免管理员手动彻底删除的种子事件/演示账号在重启时被“复活”。
        boolean freshDb=store.count("select count(*) from incident")==0;
        boolean eventsDone=metaDone("seed_events_done");
        if(!eventsDone && freshDb){
            events.importMissingEvents();
        }
        if(!metaDone("community_seed_done")){
            if(freshDb || store.count("select count(*) from contribution")==0){
                events.enrichExistingEvents();
                community.seed();
            }
            setMeta("community_seed_done");
        }
        if(!eventsDone) setMeta("seed_events_done");
        community.removeDuplicateDemoComments();
        events.applyTranslations();
        cache.evictPublished();
    }

    private boolean metaDone(String key){
        return store.count("select count(*) from app_meta where meta_key=?",key)>0;
    }
    private void setMeta(String key){
        store.db.update("insert ignore into app_meta(meta_key,meta_value) values(?,'1')",key);
    }

    /** 兼容旧库：补头像列、删除已废弃的帖子分类列与历史标签值（标签仅属于事件）、清理废弃的报道正文表。 */
    private void ensureColumns(){
        store.db.execute("drop table if exists event_reading");
        long avatar=store.count("select count(*) from information_schema.columns where table_schema=database() and table_name='app_user' and column_name='avatar'");
        if(avatar==0) store.db.execute("alter table app_user add column avatar varchar(20) null");
        if(store.count("select count(*) from information_schema.columns where table_schema=database() and table_name='app_user' and column_name='deactivated'")==0)
            store.db.execute("alter table app_user add column deactivated boolean not null default false");
        long cat=store.count("select count(*) from information_schema.columns where table_schema=database() and table_name='contribution' and column_name='category'");
        if(cat>0) store.db.execute("alter table contribution drop column category");
        long legacy=store.count("select count(*) from information_schema.columns where table_schema=database() and table_name='contribution' and column_name='labels'");
        if(legacy>0) store.db.execute("update contribution set labels=null where labels is not null");
        long idx=store.count("select count(distinct index_name) from information_schema.statistics where table_schema=database() and table_name='contribution' and index_name='idx_author_kind_vis'");
        if(idx==0) store.db.execute("alter table contribution add index idx_author_kind_vis(author,kind,visibility,id)");
        store.db.execute("""
            create table if not exists app_meta (
              meta_key varchar(64) primary key, meta_value varchar(255) not null
            )
            """);
        store.db.execute("""
            create table if not exists user_message (
              id bigint auto_increment primary key, user_id bigint not null, kind varchar(24) not null default 'SYSTEM',
              title varchar(250) not null, body text not null, link varchar(500) null, seen boolean not null default false,
              created_at datetime default current_timestamp, index(user_id,seen,id),
              foreign key(user_id) references app_user(id)
            )
            """);
    }

    private void ensureAdmin(){
        if(store.count("select count(*) from app_user where username='admin'")==0)
            store.insert("insert into app_user(username,email,nickname,password_hash,role) values(?,?,?,?,?)",
                "admin","admin@local.invalid","平台管理员",Sessions.bcrypt.encode(adminPassword),"ADMIN");
    }
}
