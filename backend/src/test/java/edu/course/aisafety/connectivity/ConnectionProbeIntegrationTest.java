package edu.course.aisafety.connectivity;

import edu.course.aisafety.AiSafetyApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(classes = AiSafetyApplication.class)
class ConnectionProbeIntegrationTest {

    @Autowired
    private ConnectionProbeMapper probeMapper;

    @Test
    void readsTheSeededValueFromMysqlThroughMybatisPlus() {
        ConnectionProbe probe = probeMapper.selectById(1L);

        assertEquals("mysql-ready", probe.getProbeValue());
    }
}
