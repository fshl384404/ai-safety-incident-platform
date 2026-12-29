package edu.course.aisafety.platform;

/** 前后台共用字段投影。公开查询还必须限制内容本身与上级对象的可见性。 */
final class ContributionSql {
    private ContributionSql() {}

    static final String FIELDS="""
        select c.id,c.author,u.nickname,u.avatar,c.kind,c.title,c.body,c.url,c.state,c.answer,c.visibility,
        c.created_at createdAt,case when c.kind='POST' then
          (select i.id from incident i where i.id=c.event_id and i.status='PUBLISHED')
          when c.kind='COMMENT' then c.event_id end eventId,c.post_id postId,
        (select count(*) from contribution x where x.post_id=c.id and x.visibility='VISIBLE') comments
        from contribution c join app_user u on u.id=c.author
        """;
    static final String VISIBLE="""
        c.visibility='VISIBLE' and (c.kind<>'COMMENT' or c.event_id is null or exists(select 1 from incident i where i.id=c.event_id and i.status='PUBLISHED'))
        and (c.post_id is null or exists(select 1 from contribution p where p.id=c.post_id and p.visibility='VISIBLE'))
        """;
}
