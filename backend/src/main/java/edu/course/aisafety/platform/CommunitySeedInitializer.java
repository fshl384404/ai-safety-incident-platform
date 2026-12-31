package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 创建本地演示用的社区账号、帖子、报告和评论。 */
@Component
class CommunitySeedInitializer {
    private final Store store;
    CommunitySeedInitializer(Store store){this.store=store;}

    /** 社区演示账号使用的昵称，避免“演示用户”这类明显模板化的名称。 */
    private static final String[] NICKNAMES = {
        "林深见鹿","安全观测员","路过的运维","小周的笔记本","NLP搬运工","午夜编译","山雨","阿澈","不睡觉的猫","旧城以西",
        "数据清洁工","半糖去冰","陈默","Kira","老K的观察","夏目","安全小白","风过无痕","一颗栗子","Rita",
        "北纬三十九","匿名读者_07","橘子汽水","周三下午","Debug人生","木子李","小满","Alan","阿墨","云端漫步",
        "清风徐来","Nova","迟到的更新","十五","小鹿乱撞","边界条件","陆离","Yuki","白噪音","程序猿甲",
        "沈知","雾里看花","七月流火","小鱼干","Chris","一叶知秋","阿Ken","糯米团子","山河","路过人间"
    };

    /** 清理演示账号发布的重复评论，每组保留最早一条。 */
    void removeDuplicateDemoComments(){
        store.db.update("""
            delete duplicate_comment from contribution duplicate_comment
            join app_user duplicate_author on duplicate_author.id=duplicate_comment.author
            join contribution kept_comment on kept_comment.id<duplicate_comment.id
                and kept_comment.kind='COMMENT'
                and kept_comment.event_id <=> duplicate_comment.event_id
                and kept_comment.post_id <=> duplicate_comment.post_id
                and kept_comment.body=duplicate_comment.body
            join app_user kept_author on kept_author.id=kept_comment.author
            where duplicate_comment.kind='COMMENT'
                and duplicate_author.username like 'demo-community-%'
                and kept_author.username like 'demo-community-%'
            """);
    }

    void seed()throws Exception {
        JsonNode root;
        try(var input=new ClassPathResource("seed-community.json").getInputStream()){
            root=store.mapper.readTree(input);
        }
        // 种子中的作者编号只在资源文件内有效。0 对应 ensureAdmin 已创建的管理员。
        var authors=new HashMap<Integer,Long>();
        authors.put(0,store.db.queryForObject("select id from app_user where username='admin'",Long.class));
        for(int i=1;i<=NICKNAMES.length;i++){
            String username="demo-community-"+i;
            authors.put(i,store.insert(
                "insert into app_user(username,email,nickname,password_hash,role) values(?,?,?,?,?)",
                username,username+"@local.invalid",NICKNAMES[i-1],
                Sessions.bcrypt.encode(UUID.randomUUID().toString()),"USER"));
        }

        // 事件表的自增主键随数据库而异。一次读取外部编号到本库主键的映射，避免逐条查询。
        var events=new HashMap<Integer,Long>();
        store.db.query("select seed_id,id from incident where seed_id is not null and status='PUBLISHED'",
            rs -> { events.put(rs.getInt("seed_id"),rs.getLong("id")); });

        // 评论通过从零开始的帖子下标定位父记录，插入顺序必须与 posts 数组一致。
        var posts=new ArrayList<Long>();
        for(JsonNode post:root.required("posts")){
            Long event=eventId(post.path("eventId"),events);
            posts.add(store.insert("""
                insert into contribution(author,kind,event_id,title,body,created_at)
                values(?,'POST',?,?,?,?)
                """,author(post,authors),event,post.required("title").asText(),
                post.required("body").asText(),createdAt(post)));
        }
        for(JsonNode report:root.required("reports")){
            Long event=eventId(report.path("eventId"),events);
            long id=store.insert("""
                insert into contribution(author,kind,event_id,title,body,url,state,answer,created_at)
                values(?,'REPORT',?,?,?,?,?,?,?)
                """,author(report,authors),event,report.required("title").asText(),
                report.required("body").asText(),report.path("url").asText(null),
                report.required("state").asText(),report.path("answer").asText(null),createdAt(report));
            if(event!=null) store.db.update("insert into report_event(report_id,event_id) values(?,?)",id,event);
        }

        var comments=new ArrayList<Object[]>();
        for(JsonNode comment:root.required("comments")){
            boolean onPost=comment.hasNonNull("parentIndex");
            if(onPost==comment.hasNonNull("eventSeedId"))
                throw new IllegalStateException("社区评论必须且只能关联一个帖子或事件");
            Long post=onPost?posts.get(comment.get("parentIndex").asInt(-1)):null;
            Long event=eventId(comment.path("eventSeedId"),events);
            comments.add(new Object[]{author(comment,authors),event,post,comment.required("body").asText(),createdAt(comment)});
        }
        store.db.batchUpdate("""
            insert into contribution(author,kind,event_id,post_id,title,body,created_at)
            values(?,'COMMENT',?,?,'',?,?)
            """,comments);
    }

    private static long author(JsonNode item,Map<Integer,Long> authors){
        int key=item.required("author").asInt(-1);
        Long id=authors.get(key);
        if(id==null) throw new IllegalStateException("未知的社区作者编号："+key);
        return id;
    }

    private static LocalDateTime createdAt(JsonNode item){
        return LocalDateTime.parse(item.required("createdAt").asText());
    }

    private static Long eventId(JsonNode seed,Map<Integer,Long> events){
        if(seed.isMissingNode() || seed.isNull()) return null;
        Long id=events.get(seed.asInt(-1));
        if(id==null) throw new IllegalStateException("社区数据引用的公开事件不存在："+seed);
        return id;
    }
}
