package edu.course.aisafety.platform;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface AccountMapper extends BaseMapper<AccountMapper.Account> {
    @TableName("app_user")
    class Account {
        public Long id;
        public String username,email,nickname,passwordHash,role;
        public Boolean enabled;
        // enabled 允许管理员切换，deactivated 标识已完成匿名化的永久注销记录。
        public Boolean deactivated;
        public Integer generation;
    }
}
