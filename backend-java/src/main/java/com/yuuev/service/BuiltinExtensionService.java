package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yuuev.entity.UserPluginSkill;
import com.yuuev.mapper.UserPluginSkillMapper;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class BuiltinExtensionService {

    private final UserPluginSkillMapper extensionMapper;

    public BuiltinExtensionService(UserPluginSkillMapper extensionMapper) {
        this.extensionMapper = extensionMapper;
    }

    public void initDefaultsForUser(Long userId) {
        List<UserPluginSkill> defaults = buildDefaultItems(userId);

        for (UserPluginSkill item : defaults) {
            Long exists = extensionMapper.selectCount(
                    new LambdaQueryWrapper<UserPluginSkill>()
                            .eq(UserPluginSkill::getUserId, userId)
                            .eq(UserPluginSkill::getItemType, item.getItemType())
                            .eq(UserPluginSkill::getCode, item.getCode())
            );
            if (exists == null || exists == 0) {
                extensionMapper.insert(item);
            }
        }
    }

    public List<UserPluginSkill> buildGuestCatalog() {
        List<UserPluginSkill> items = buildDefaultItems(0L);
        for (int i = 0; i < items.size(); i++) {
            items.get(i).setId((long) (i + 1));
        }
        return items;
    }

    private List<UserPluginSkill> buildDefaultItems(Long userId) {
        return List.of(
                buildItem(userId, "PLUGIN", "amap_poi", "高德 POI 与实时天气",
                        "查询城市热门景点、餐厅营业时间、评分人均与实时天气（带 Redis 缓存）", null),
                buildItem(userId, "PLUGIN", "amap_route", "高德路径规划与通勤矩阵",
                        "计算多点间真实步行/公交/驾车距离与耗时，并输出路径折线坐标", null),
                buildItem(userId, "PLUGIN", "web_search", "联网实时检索",
                        "补充实时攻略、真实口碑避坑信息与最新开放公告", null),
                buildItem(userId, "PLUGIN", "image_gen", "AI 文生图",
                        "调用已识别文生图模型在画室或对话内生成图片并同步画廊", null),
                buildItem(userId, "PLUGIN", "vision_read", "视觉识图理解",
                        "解析用户上传的图片附件并与上下文融合回答", null),
                buildItem(userId, "PLUGIN", "memory_recall", "跨会话历史记忆检索",
                        "新对话时按需检索你在本库中的历史会话片段并附可跳转溯源", null),
                buildItem(userId, "PLUGIN", "memory_auto_save", "自动提炼长期记忆",
                        "对话结束后在后台异步提取长期个人事实与偏好存入个人记忆库", null),
                buildItem(userId, "PLUGIN", "browser_use", "浏览器自主操作",
                        "使用无头浏览器多步搜索、点击浏览网页并在右侧实时直播画面（必应中文，单次上限 12 步）", null),
                buildItem(userId, "SKILL", "travel_concierge", "顺路避坑出行顾问",
                        "优先核对闭馆日、营业时段与真实通勤耗时，输出必看必点与防踩坑建议",
                        """
                        # Skill: 顺路避坑出行顾问
                        - 必须以高德 POI 返回的营业时间、闭馆日与地址为事实基准，不得臆造开放信息。
                        - 优先按地理方位顺路串联（如东->中->南），减少折返通勤。
                        - 输出结构：推荐理由、必看/必点清单、真实避坑提醒、步行顺路搭配。
                        """),
                buildItem(userId, "SKILL", "concise_coder", "精炼工程代码助手",
                        "输出直接可运行的最小必要代码与清晰原理解释，避免冗余废话",
                        """
                        # Skill: 精炼工程代码助手
                        - 回答直奔主题，优先给出结构清晰、类型安全的最小可运行实现。
                        - 明确指出边界条件、性能权衡与潜在安全隐患。
                        """),
                buildItem(userId, "SKILL", "browser_operator", "浏览器操控专家",
                        "规划多步网页搜索、正文核验与分步解题讲解，遇验证码/登录墙自动暂停",
                        """
                        # Skill: 浏览器操控专家
                        - 优先通过必应中文检索权威来源，点入核心网页核实正文与最新数据，不凭搜索摘要臆断。
                        - 遇到学习题目或专业问题时，先检索确认公式、定理或官方规范，再给出清晰的逐步推导与验证。
                        - 遇到人机验证、登录墙、付费页或敏感表单提交时，立刻停止操作并汇报当前状态。
                        - 最终回答结构清晰，注明参考网页来源与核心结论。
                        """)
        );
    }

    private UserPluginSkill buildItem(
            Long userId,
            String itemType,
            String code,
            String name,
            String description,
            String skillMarkdown
    ) {
        UserPluginSkill entity = new UserPluginSkill();
        entity.setUserId(userId);
        entity.setItemType(itemType);
        entity.setCode(code);
        entity.setName(name);
        entity.setDescription(description);
        entity.setEnabled(1);
        entity.setIsBuiltin(1);
        entity.setSkillMarkdown(skillMarkdown);
        return entity;
    }
}
