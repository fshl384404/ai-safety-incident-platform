package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.sql.Statement;
import java.util.*;

@Component
class Store {
    final JdbcTemplate db;
    final ObjectMapper mapper;
    Store(JdbcTemplate db, ObjectMapper mapper) { this.db=db; this.mapper=mapper; }

    long insert(String sql,Object... args) {
        var key = new GeneratedKeyHolder();
        db.update(c -> {
            var s=c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for(int i=0;i<args.length;i++) s.setObject(i+1,args[i]);
            return s;
        },key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }
    long count(String sql,Object... args){ return db.queryForObject(sql,Long.class,args); }
    ObjectNode json(Object value){
        try { return (ObjectNode)mapper.readTree(value.toString()); }
        catch(Exception e){ throw new IllegalStateException("无效的事件记录",e); }
    }
    void audit(long user,String action,long target,String note){
        db.update("insert into audit(actor,action,target,note) values(?,?,?,?)",user,action,target,note);
    }
    static void check(boolean ok,String message){
        if(!ok) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,message);
    }
    static void conflict(boolean ok){
        if(!ok) throw new ResponseStatusException(HttpStatus.CONFLICT,"记录已变动，请先复制本页编辑内容并刷新后重试");
    }
    static String text(JsonNode data,String key,int limit,boolean required) {
        String v=data.path(key).asText("").strip();
        check(!required || !v.isBlank(),"请填写必填项 "+key);
        check(v.length()<=limit,key+" 不能超过 "+limit+" 字");
        return v;
    }
    static String url(JsonNode data,boolean required) {
        String v=text(data,"url",1500,required);
        if(!v.isEmpty()){
            URI uri=URI.create(v);
            check(uri.getHost()!=null && Set.of("http","https").contains(uri.getScheme()) && uri.getUserInfo()==null,"请填写完整的 HTTP 或 HTTPS 来源网址");
        }
        return v;
    }
    Map<String,Object> list(String sql,List<Object> params,int page,int size){
        check(page>0 && page<=100000 && size>0 && size<=100,"页码或每页条数无效");
        long total=count("select count(*) from ("+sql+") results",params.toArray());
        var args=new ArrayList<>(params);
        args.add(size);
        args.add((page-1)*size);
        var items=db.queryForList(sql+" limit ? offset ?",args.toArray());
        return Map.of("items",items,"total",total,"page",page,"size",size,"pages",Math.max(1,(total+size-1)/size));
    }
}
