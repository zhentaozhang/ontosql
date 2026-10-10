package com.ontoiq.web;

import com.ontoiq.ontology.ops.OntologyAdminService;
import com.ontoiq.ontology.ops.OpsRequests;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 本体运维端点（契约第 9 节）：实例/同义词/映射写操作、热加载、变更历史、回退、覆盖扫描。
 * 变更类端点保存后自动热加载并重跑本体侧校验，响应统一携带验证报告。
 *
 */
@Tag(name = "本体运维与管理接口", description = "实例/同义词动态变更、映射更新、变更审计回滚与覆盖扫描（需 ADMIN 权限）")
@RestController
@RequestMapping("/api/ontology/admin")
public class OntologyAdminController {

    private final OntologyAdminService adminService;

    public OntologyAdminController(OntologyAdminService adminService) {
        this.adminService = adminService;
    }

    /**
     * 实例列表（含同义词、映射、protected 标记）
     */
    @Operation(summary = "查询实例运维列表", description = "按概念类或全量列出实例列表，包含所属同义词、物理映射及受保护标记")
    @GetMapping("/instances")
    public List<Map<String, Object>> instances(@RequestParam(required = false) String classCode) {
        return adminService.instances(classCode);
    }

    /**
     * 创建实例（可携带同义词与映射）
     */
    @Operation(summary = "创建本体实例", description = "创建新概念实例，可原子化挂载初始同义词与物理数据映射")
    @PostMapping("/instance")
    public Map<String, Object> create(@RequestBody OpsRequests.CreateInstanceBody body) {
        return adminService.createInstance(body);
    }

    /**
     * 改名/备注（code 不可改）
     */
    @Operation(summary = "修改实例名称或备注")
    @PostMapping("/instance/update")
    public Map<String, Object> update(@RequestBody OpsRequests.UpdateInstanceBody body) {
        return adminService.updateInstance(body);
    }

    @Operation(summary = "级联删除实例", description = "物理删除实例并级联清理关联同义词与物理映射（受保护核心实例禁止删除）")
    @PostMapping("/instance/delete")
    public Map<String, Object> delete(@RequestBody OpsRequests.CodeBody body) {
        return adminService.deleteInstance(body.getCode());
    }

    @Operation(summary = "添加同义词", description = "为概念实例挂载临床别名/商品名/中英缩写")
    @PostMapping("/synonym/add")
    public Map<String, Object> addSynonym(@RequestBody OpsRequests.SynonymBody body) {
        return adminService.addSynonym(body);
    }

    @Operation(summary = "删除同义词", description = "删除指定的同义词词条（核心类级同义词受保护禁止删除）")
    @PostMapping("/synonym/delete")
    public Map<String, Object> deleteSynonym(@RequestBody OpsRequests.TermBody body) {
        return adminService.removeSynonym(body.getTerm());
    }

    @Operation(summary = "更新物理字段映射", description = "更新实例的 SQL 生成谓词表达式（内置 SQL 白名单校验）")
    @PostMapping("/mapping/update")
    public Map<String, Object> updateMapping(@RequestBody OpsRequests.MappingUpdateBody body) {
        return adminService.updateMapping(body);
    }

    @Operation(summary = "手动触发本体内存热重载")
    @PostMapping("/reload")
    public Map<String, Object> reload() {
        return adminService.manualReload();
    }

    @Operation(summary = "查询最近变更审计日志")
    @GetMapping("/changes")
    public List<Map<String, Object>> changes() {
        return adminService.changes();
    }

    @Operation(summary = "回退最近一次变更集", description = "原子化回退最近的操作（防连续二次回退造成环路）")
    @PostMapping("/revert")
    public Map<String, Object> revert() {
        return adminService.revert();
    }

    @Operation(summary = "扫描本体覆盖缺口", description = "自动扫描物理数据库中未建立本体映射的疾病/药品/检验孤岛数据")
    @GetMapping("/coverage")
    public Map<String, Object> coverage() {
        return adminService.coverage();
    }
}
