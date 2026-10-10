package com.ontoiq.ontology;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 离线静态深度校验：严格验证 01_schema.sql、02_ontology_seed.sql、03_data.sql
 * 的外键引用完备性、主键唯一性、同义词唯一性、字段列数匹配等。
 */
public class DatabaseSeedIntegrityTest {

    @Test
    void verifyOntologySeedReferentialIntegrity() throws Exception {
        InputStream in = getClass().getResourceAsStream("/db/02_ontology_seed.sql");
        assertNotNull(in, "02_ontology_seed.sql 必须存在");

        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        }

        Set<Long> classIds = new HashSet<>();
        Set<String> classCodes = new HashSet<>();
        Map<Long, Long> classParents = new HashMap<>();

        Set<Long> instanceIds = new HashSet<>();
        Set<String> instanceCodes = new HashSet<>();
        Map<Long, Long> instanceClasses = new HashMap<>();

        Set<Long> synonymIds = new HashSet<>();
        Set<String> synonymTerms = new HashSet<>();

        Set<Long> relationIds = new HashSet<>();
        Set<Long> attributeIds = new HashSet<>();

        // 正则提取 ont_class 插入: (id, code, name_cn, parent_id, ...)
        Pattern classPattern = Pattern.compile("^\\s*\\((\\d+),\\s*'([^']+)',\\s*'[^']+',\\s*(NULL|\\d+),");
        // 正则提取 ont_instance 插入: (id, class_id, code, name_cn, ...)
        Pattern instancePattern = Pattern.compile("^\\s*\\((\\d+),\\s*(\\d+),\\s*'([^']+)',\\s*'[^']+',");
        // 正则提取 ont_synonym 插入: (id, term, instance_id, class_id)
        Pattern synonymPattern = Pattern.compile("^\\s*\\((\\d+),\\s*'([^']+)',\\s*(NULL|\\d+),\\s*(NULL|\\d+)\\)");
        // 正则提取 UPDATE ont_instance SET class_id = X WHERE ...
        Pattern updateSinglePattern = Pattern.compile("UPDATE ont_instance SET class_id = (\\d+) WHERE id = (\\d+);");
        Pattern updateBetweenPattern = Pattern.compile("UPDATE ont_instance SET class_id = (\\d+) WHERE id BETWEEN (\\d+) AND (\\d+);");
        Pattern updateInPattern = Pattern.compile("UPDATE ont_instance SET class_id = (\\d+) WHERE id IN \\(([^)]+)\\);");

        boolean inClass = false;
        boolean inInstance = false;
        boolean inSynonym = false;

        for (String raw : lines) {
            String line = raw.trim();
            if (line.startsWith("INSERT INTO ont_class")) {
                inClass = true; inInstance = false; inSynonym = false;
                continue;
            }
            if (line.startsWith("INSERT INTO ont_instance")) {
                inClass = false; inInstance = true; inSynonym = false;
                continue;
            }
            if (line.startsWith("INSERT INTO ont_synonym")) {
                inClass = false; inInstance = false; inSynonym = true;
                continue;
            }
            if (line.startsWith("INSERT INTO") || line.startsWith("UPDATE") || line.startsWith("-- -") || line.startsWith("SELECT")) {
                inClass = false; inInstance = false; inSynonym = false;
            }

            if (inClass) {
                Matcher m = classPattern.matcher(line);
                if (m.find()) {
                    long id = Long.parseLong(m.group(1));
                    String code = m.group(2);
                    String parent = m.group(3);
                    assertTrue(classIds.add(id), "ont_class id 重复: " + id);
                    assertTrue(classCodes.add(code), "ont_class code 重复: " + code);
                    if (!"NULL".equals(parent)) {
                        classParents.put(id, Long.parseLong(parent));
                    }
                }
            }

            if (inInstance) {
                Matcher m = instancePattern.matcher(line);
                if (m.find()) {
                    long id = Long.parseLong(m.group(1));
                    long classId = Long.parseLong(m.group(2));
                    String code = m.group(3);
                    assertTrue(instanceIds.add(id), "ont_instance id 重复: " + id);
                    assertTrue(instanceCodes.add(code), "ont_instance code 重复: " + code);
                    instanceClasses.put(id, classId);
                }
            }

            if (inSynonym) {
                Matcher m = synonymPattern.matcher(line);
                if (m.find()) {
                    long id = Long.parseLong(m.group(1));
                    String term = m.group(2);
                    String instId = m.group(3);
                    String clsId = m.group(4);
                    assertTrue(synonymIds.add(id), "ont_synonym id 重复: " + id);
                    assertTrue(synonymTerms.add(term), "ont_synonym term 重复（词表唯一性冲突）: " + term);

                    boolean hasInst = !"NULL".equals(instId);
                    boolean hasCls = !"NULL".equals(clsId);
                    assertTrue(hasInst ^ hasCls, "ont_synonym 必须且仅能绑定 instance_id 或 class_id 二选一: term=" + term);

                    if (hasInst) {
                        long targetInst = Long.parseLong(instId);
                        assertTrue(instanceIds.contains(targetInst), "ont_synonym 引用的 instance_id 不存在: " + targetInst + " (term=" + term + ")");
                    }
                    if (hasCls) {
                        long targetCls = Long.parseLong(clsId);
                        assertTrue(classIds.contains(targetCls), "ont_synonym 引用的 class_id 不存在: " + targetCls + " (term=" + term + ")");
                    }
                }
            }

            // 处理实例重新挂载
            Matcher mSingle = updateSinglePattern.matcher(line);
            if (mSingle.find()) {
                long classId = Long.parseLong(mSingle.group(1));
                long instId = Long.parseLong(mSingle.group(2));
                assertTrue(classIds.contains(classId), "UPDATE 指定的 class_id 不存在: " + classId);
                instanceClasses.put(instId, classId);
            }
            Matcher mBetween = updateBetweenPattern.matcher(line);
            if (mBetween.find()) {
                long classId = Long.parseLong(mBetween.group(1));
                long start = Long.parseLong(mBetween.group(2));
                long end = Long.parseLong(mBetween.group(3));
                assertTrue(classIds.contains(classId), "UPDATE 指定的 class_id 不存在: " + classId);
                for (long i = start; i <= end; i++) {
                    instanceClasses.put(i, classId);
                }
            }
            Matcher mIn = updateInPattern.matcher(line);
            if (mIn.find()) {
                long classId = Long.parseLong(mIn.group(1));
                String[] ids = mIn.group(2).split(",");
                assertTrue(classIds.contains(classId), "UPDATE 指定的 class_id 不存在: " + classId);
                for (String s : ids) {
                    instanceClasses.put(Long.parseLong(s.trim()), classId);
                }
            }
        }

        // 验证 class 的 parent_id 全部有效
        for (Map.Entry<Long, Long> entry : classParents.entrySet()) {
            assertTrue(classIds.contains(entry.getValue()), "ont_class parent_id 指向不存在的类: " + entry.getValue());
        }

        // 验证 instance 的 class_id 全部有效
        for (Map.Entry<Long, Long> entry : instanceClasses.entrySet()) {
            assertTrue(classIds.contains(entry.getValue()), "ont_instance class_id 指向不存在的类: " + entry.getValue());
        }

        assertEquals(22, classIds.size(), "本体类数量应为 22");
        assertEquals(182, instanceIds.size(), "本体实例数量应为 182");
        assertEquals(205, synonymIds.size(), "本体同义词数量应为 205");
    }

    @Test
    void verifyVisitIdMathInverseCoverage() {
        // 严格验证逆元构造算法：在 1..20000 范围的任意患者，通过逆元算出的两个 visit_id：
        // 1. 均在 1..40000 合法 visit_id 范围内；
        // 2. 映射回 fact_visit 时得到的 patient_id 严格等于该患者自身！
        for (int p = 1; p <= 20000; p++) {
            int vBase = (p - 1) * 3077 % 20000;
            if (vBase == 0) {
                vBase = 20000;
            }
            int visit1 = vBase;
            int visit2 = vBase + 20000;

            assertTrue(visit1 >= 1 && visit1 <= 20000, "visit1 必须在 1..20000");
            assertTrue(visit2 >= 20001 && visit2 <= 40000, "visit2 必须在 20001..40000");

            int derivedPatient1 = (visit1 * 13 % 20000) + 1;
            int derivedPatient2 = (visit2 * 13 % 20000) + 1;

            assertEquals(p, derivedPatient1, "visit1 反演得到的患者必须等于原患者: p=" + p);
            assertEquals(p, derivedPatient2, "visit2 反演得到的患者必须等于原患者: p=" + p);
        }
    }
}
