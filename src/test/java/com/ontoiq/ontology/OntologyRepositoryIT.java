package com.ontoiq.ontology;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

@EnabledIf("com.ontoiq.testsupport.DbAvailability#reachable")
@SpringBootTest
@TestPropertySource(properties = {
        "ontoiq.security.users[0].username=admin",
        "ontoiq.security.users[0].password=ontoiq-demo",
        "ontoiq.security.users[0].roles[0]=ROLE_ADMIN",
        "ontoiq.llm.enabled=false"
})
@DisplayName("OntologyRepository 真实数据库元数据加载与热加载集成测试")
class OntologyRepositoryIT {

    @Autowired
    private OntologyRepository repository;

    @Test
    @DisplayName("启动加载真实数据库 ont_* 表构建完整本体图谱")
    void getModel_LoadsRealDatabaseOntology() {
        OntologyModel model = repository.getModel();
        assertNotNull(model, "本体模型不应为空");

        // 验证关键概念类加载
        assertNotNull(model.classByCode("CLS_PERSON"), "应加载患者类");
        assertNotNull(model.classByCode("CLS_DISEASE"), "应加载疾病类");
        assertNotNull(model.classByCode("CLS_DRUG"), "应加载药品类");
        assertNotNull(model.classByCode("CLS_LAB_TEST"), "应加载检验项目类");

        // 验证核心保护实例
        OntologyModel.OntInstance e11 = model.instanceByCode("E11");
        assertNotNull(e11, "应加载 E11 (2型糖尿病) 实例");
        assertEquals("CLS_DIABETES", e11.getClassCode());

        OntologyModel.OntInstance metformin = model.instanceByCode("D_METFORMIN");
        assertNotNull(metformin, "应加载 D_METFORMIN (二甲双胍) 实例");

        // 验证同义词映射
        assertEquals("D_METFORMIN", model.synonymsOfTerm("格华止").get(0).getInstanceCode(), "同义词'格华止'应解析为 D_METFORMIN");
        assertEquals("E11", model.synonymsOfTerm("糖尿病II型").get(0).getInstanceCode(), "同义词'糖尿病II型'应解析为 E11");

        // 验证物理表映射
        OntologyModel.OntMapping drugMapping = model.instanceMapping("D_METFORMIN");
        assertNotNull(drugMapping, "二甲双胍物理映射不应为空");
        assertEquals("fact_medication", drugMapping.getTableName());
    }

    @Test
    @DisplayName("热加载 reload 重建模型并原子替换引用")
    void reload_RebuildsModelAndSwapsReference() {
        OntologyModel before = repository.getModel();

        OntologyModel after = repository.reload();

        assertNotNull(after, "热加载后模型不应为空");
        assertNotSame(before, after, "reload 必须生成并替换为新的模型对象");
        assertSame(after, repository.getModel(), "后续 getModel 必须返回最新模型");
        assertNotNull(after.instanceByCode("E11"), "新模型中数据依然完整有效");
    }
}
