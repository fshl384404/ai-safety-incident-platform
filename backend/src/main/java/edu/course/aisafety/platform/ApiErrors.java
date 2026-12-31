package edu.course.aisafety.platform;

import org.springframework.dao.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

/** 将业务异常和数据访问异常映射为 HTTP 状态码及 message 字段，与前端 api.js 的错误解析约定一致。 */
@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> business(ResponseStatusException e){return ResponseEntity.status(e.getStatusCode()).body(Map.of("message",e.getReason()));}
    @ExceptionHandler(EmptyResultDataAccessException.class)
    ResponseEntity<?> missing(){return ResponseEntity.status(404).body(Map.of("message","内容不存在或已下线"));}
    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<?> duplicate(){return ResponseEntity.status(409).body(Map.of("message","记录重复或仍有关联，请检查后重试"));}
    @ExceptionHandler({IllegalArgumentException.class, java.time.DateTimeException.class,
        org.springframework.http.converter.HttpMessageNotReadableException.class,org.springframework.web.bind.ServletRequestBindingException.class})
    ResponseEntity<?> bad(){return ResponseEntity.badRequest().body(Map.of("message","请检查日期、网址与输入格式"));}
}
