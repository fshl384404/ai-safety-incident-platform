package edu.course.aisafety.connectivity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("connection_probe")
public class ConnectionProbe {

    @TableId(type = IdType.INPUT)
    private Long id;

    private String probeValue;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getProbeValue() {
        return probeValue;
    }

    public void setProbeValue(String probeValue) {
        this.probeValue = probeValue;
    }
}
