/**
 * 产品品牌常量 —— 唯一真相。
 *
 * 为什么要单独一个文件：品牌名是**最容易散落**的一类文本 —— 页头、登录页、
 * 文档标题、favicon、构建产物名、导出文件名……散着写的话，改一次品牌就要靠 grep 去追，
 * 而 grep 追不干净的那些地方**不会报错**，只会让某个角落一直留着旧名字
 * （本项目已经踩过同形状的坑：导航分组写死路径前缀，5 个页面静默归错组）。
 *
 * 命名口径：产品名统一写 **AI_PLM**（下划线），与 Maven 的 `<name>AI_PLM</name>` 一致。
 * 历史上界面里写作 "AI-PLM"（连字符），两种写法并存过 —— 现在收成一种。
 */
export const APP_NAME = 'AI_PLM'
export const APP_SUBTITLE = '产品生命周期管理'
export const APP_TAGLINE = '离散制造 · 自研 PDM/PLM'
export const APP_VERSION = '1.0.0'

/** 文档标题：`物料主数据 · AI_PLM`。router.afterEach 与各详情页统一走这里 */
export function titleWith(title) {
  return title ? `${title} · ${APP_NAME}` : APP_NAME
}
