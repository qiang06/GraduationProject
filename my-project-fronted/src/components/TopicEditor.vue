<!--
  发帖 / 编辑帖子抽屉（TopicEditor）—— 帖子广场与三个分类页共用同一个实例（IndexView 的 <component :is> 没有 :key）。

  - 打开时由 props.show 的 watcher 重置表单，正文清空统一走 clearBody()：
    只把 editor.text 置空没用，@vueup/vue-quill 的 content watcher 对空值直接 return，
    Quill 文档里上一次的正文还在 —— 必须再调 getQuill().setText('')（见 AGENTS.md 坑 34）。
  - 类型下拉必须过滤 id > 0：store 里的第一个「全部」是 id=0 的伪分类，不是可发布类型。
  - extraFields 按分类的 EXTRA_KEYS 动态生成（失物招领 item/place/happenedAt/contact、
    校园活动 startAt/endAt/place/organizer，表白墙无额外字段），后端只接受白名单键，新增字段两边都要改（坑 12）。
  - 图片（工具栏按钮 / 粘贴 / 拖拽）统一走 utils/quillSetup.js 的 createImageUploader()，
    不要再给 toolbar.handlers 写 image，也不要装 Quill 1 时代的 ImageExtend（坑 35）。
  - 两个长度管的是不同东西：字数计数条（plainTextLength/contentLength）只是给人看的，
    真正拦截的是 submitTopic() 里对 quill.root.innerHTML.length 的检查 —— 后端校验的也是 HTML 字符数，
    按纯文本长度判断会漏挡格式多/图片多的帖子，用户只会看到一句「请求参数有误」。

  架构位置：只负责「收集 + 校验 + 派发」，不碰网络。新建走 submit、编辑走 update，
  真正的 apiForumCreate / apiForumUpdate 由父组件 TopicList 调用，
  所以按钮的 loading、成功后关抽屉、刷新列表都在父组件一侧统一处理。
  另外它是**受控抽屉**：:model-value="show" 但不写 v-model，
  关闭只抛 close 事件，由父组件改 show，否则父组件状态与抽屉会不同步（点遮罩关掉后 props.show 仍为 true）。
-->
<script setup>
import {Check, Document} from "@element-plus/icons-vue";
import {computed, reactive, ref, onMounted, watch} from "vue";
import {QuillEditor} from "@vueup/vue-quill";
import "@vueup/vue-quill/dist/vue-quill.snow.css";
import {ElMessage} from "element-plus";
// 富文本的图片上传统一走 utils/quillSetup 的 Quill 2 uploader（不要再加 ImageExtend，见坑 35）
import {createImageUploader} from "@/utils/quillSetup";
import {apiForumTypes} from "@/net/api";
import {useStore} from "@/store";
import ColorDot from "@/components/ColorDot.vue";

/** Pinia 实例：只读 forum.types 复用 IndexView 拉过的分类，本组件不主动刷新 store */
const store = useStore()

/** 组件入参：show 控制抽屉开合、editTopic 是编辑态回填的数据源、defaultType 是分类页预设的类型 code */
const props = defineProps({
    show: Boolean,
    editTopic: Object,
    // 从分类页进入时预设类型，如 lost / activity / confession
    defaultType: String
})

/** 三个外向事件：close 请求关闭、submit 新建、update 保存修改；数据组装与校验在本组件内完成 */
const emit = defineEmits(['close', 'submit', 'update'])

/** 表单状态集中放一个 reactive：重置时逐字段覆盖即可，避免散成多个 ref 后漏清某一项 */
const editor = reactive({
    /** 选中分类的整个对象（不是 id），下拉框按对象绑定，需要 id 时再取 type.id */
    type: null,
    title: '',
    /** 正文 HTML，与 quill-editor 的 v-model:content 双向绑定 */
    text: '',
    /** 历史遗留字段，模板与提交逻辑都不再读取；真正生效的是下面动态挂上的 uploading */
    loading: false,
    /** 可选分类列表：**保留** store 里的原样（含 id=0 的「全部」），过滤放在模板的下拉项上 */
    types: [],
    // 类型专属字段：失物招领/校园活动会用到
    extra: {}
})

/** Quill 组件实例：只有两处要用底层 API —— 清正文 setText('')、提交时读 root.innerHTML */
const refEditor = ref()

/**
 * 详情接口返回的 type 是整数 id，而下拉框绑定的是整个类型对象。
 * 不做转换的话，编辑帖子时下拉框会是空的。
 */
function resolveType(value) {
    // 空值直接给 null，让下拉框显示 placeholder 而不是 undefined
    if (!value) return null
    // 已经是对象（新建时刚选的）就原样返回，避免多一次 find 把引用换掉
    if (typeof value === 'object') return value
    // 整数 id → 在已加载的分类里反查；分类被后台删掉时返回 null，下拉框退化为未选
    return editor.types.find(item => item.id === value) || null
}

/** 当前选中的类型对象，供下拉框前缀圆点与下方说明使用 */
const selectedType = computed(() => resolveType(editor.type))
/** 分类 code（lost / activity / confession…），决定 extraFields 展示哪些字段 */
const selectedTypeCode = computed(() => selectedType.value ? selectedType.value.code : '')
/** 编辑态判定：必须同时有 editTopic 和 id，否则点了「编辑」但对象是空壳时会走到新建逻辑 */
const isEditMode = computed(() => !!props.editTopic && !!props.editTopic.id)

// 每种分类需要填写哪些结构化字段；表白墙不需要额外字段，匿名由类型控制
const extraFields = computed(() => {
    // 用 code 而不是 id 做分支：id 是自增的、换库就变，code 是稳定标识
    switch (selectedTypeCode.value) {
        // 失物招领：物品 / 地点 / 时间 / 联系方式，与后端 EXTRA_KEYS 的四个键一一对应
        case 'lost':
            return [
                {key: 'item', label: '物品', placeholder: '如：校园卡 / 黑色雨伞'},
                {key: 'place', label: '地点', placeholder: '如：一食堂二楼'},
                // datetime: true 决定这一项渲染成日期时间选择器而不是文本框
                {key: 'happenedAt', label: '时间', placeholder: '选择日期时间', datetime: true},
                {key: 'contact', label: '联系方式', placeholder: '如：QQ / 微信 / 手机号'}
            ]
        // 校园活动：起止时间 / 地点 / 主办方，同样对齐后端白名单
        case 'activity':
            return [
                {key: 'startAt', label: '开始时间', placeholder: '选择日期时间', datetime: true},
                {key: 'endAt', label: '结束时间', placeholder: '选择日期时间', datetime: true},
                // 只有时间字段走日期选择器，地点/主办方是纯文本，maxlength 120 与后端截断长度一致
                {key: 'place', label: '活动地点', placeholder: '如：图书馆报告厅'},
                {key: 'organizer', label: '主办方', placeholder: '如：学生会 / 计算机协会'}
            ]
        // 其他分类（经验分享、表白墙等）不展示额外字段块，整个区域由 v-if="extraFields.length" 隐藏
        default:
            return []
    }
})

/** 从分类页进入时把路由 meta 里的类型 code 预选上；编辑态或列表未加载时什么都不做 */
function applyDefaultType() {
    // 编辑已有帖子不能被预设类型覆盖，所以编辑态直接返回；分类还没加载也无从匹配
    if (props.editTopic || !props.defaultType || !editor.types.length) return
    // 按 code 找（不是按 id），与 extraFields 的分支口径保持一致
    const target = editor.types.find(item => item.code === props.defaultType)
    // 找不到（后台删了该分类）就保持未选，不抛错
    if (target) editor.type = target
}

/**
 * 清空富文本编辑区。
 *
 * 只把 editor.text 置空是不够的：vue-quill 的 content watcher 第一句就是
 * `if (!quill || !newContent || internalModelEquals(newContent)) return`，
 * 空字符串会直接 return，Quill 里上一次的正文留在原地。
 * 于是「在帖子广场写一半/发完，换到失物招领再点发帖」还能看到旧内容。
 * 必须直接调用 Quill 的 API（setText 会同时更新内部 delta 与 DOM，并回传 v-model）。
 */
function clearBody() {
    // 先把绑定的字符串清掉，父组件读到的 v-model 立刻是空
    editor.text = ''
    try {
        // 再清 Quill 内部文档；可选链是因为抽屉首次打开时 refEditor 还是 undefined
        refEditor.value?.getQuill().setText('')
    } catch (e) {
        // 抽屉第一次打开、编辑器还没 ready：此时没有旧内容需要清
    }
}

/** 抽屉每次打开都重置表单：编辑态回填、新建态清空并按需预选分类 */
watch(() => props.show, (val) => {
    // 只在「打开」时动手；关闭事件由父组件处理，这里清理会闪一下空白
    if (!val) return
    if (props.editTopic) {
        // 编辑态：id → 对象、标题、extra 深拷贝一份，避免直接改父组件传进来的对象
        editor.type = resolveType(props.editTopic.type)
        editor.title = props.editTopic.title || ''
        editor.extra = {...(props.editTopic.extra || {})}
        // 有正文就回填（v-model 同值不会触发 Quill 重置，属于正常回填路径）
        if (props.editTopic.content) {
            editor.text = props.editTopic.content
        } else {
            // 老帖子可能没有正文：走 clearBody 保证 Quill 里不是上一次残留
            clearBody()
        }
    } else {
        // 新建态：三项一起清，正文必须走 clearBody（见上方注释与坑 34）
        editor.type = null
        editor.title = ''
        editor.extra = {}
        clearBody()
        // 清完再预选分类，否则 applyDefaultType 会被上面刚置空的 type 覆盖
        applyDefaultType()
    }
})

/** 加载分类下拉数据：优先复用 store 缓存，缓存为空才发一次请求 */
function loadTypes() {
    // 分类元数据已在 IndexView 拉过一次，这里直接复用，避免每次打开编辑器都请求
    if (store.forum.types.length) {
        editor.types = store.forum.types
        // 缓存命中时也要补一次回填：watcher 可能比分类列表先跑（show 变 true 时 types 还是空数组）
        if (props.show && props.editTopic) {
            editor.type = resolveType(props.editTopic.type)
        } else {
            applyDefaultType()
        }
        // 命中缓存即完成，不再发请求
        return
    }
    // 缓存未命中：真发一次 /api/forum/types；只更新本地副本，不回写 store（store 由 IndexView 维护）
    apiForumTypes((data) => {
        editor.types = data || []
        // store 里的分类由 IndexView 统一维护（含「全部」伪分类），这里只更新本地副本
        // 类型列表是异步加载的：编辑态下若打开抽屉时列表还没到，
        // 这里补一次解析，否则下拉框会一直空白
        if (props.show && props.editTopic) {
            editor.type = resolveType(props.editTopic.type)
        } else {
            applyDefaultType()
        }
        // 顺序要紧：editor.types 必须先赋值再解析，resolveType 要靠它把 code 映射成 id
    })
}

// 组件挂载即加载分类，不能等到 show 变 true —— 抽屉首帧就要有下拉项
onMounted(loadTypes)

// 正文上限用字符数：与后端 @Length(max=20000) 对齐，改这里必须同步后端
const CONTENT_LIMIT = 20000
// 标题上限：与 el-input 的 maxlength 和后端校验保持一致
const TITLE_LIMIT = 30
// 85% 开始黄色预警，给用户留出删减空间；低于它就只显示常规灰色计数
const WARN_THRESHOLD = Math.floor(CONTENT_LIMIT * 0.85)

// 纯文本字数：用户能理解的数字
const plainTextLength = ref(0)
// 提交内容的字符数：后端 @Length 校验的正是它（含 HTML 标签与图片地址）
const contentLength = ref(0)

/** 接近上限：计数条转成警告色并额外显示「含格式与图片」的字符数 */
const nearLimit = computed(() => contentLength.value >= WARN_THRESHOLD)
/** 已超上限：计数条转红，并在文案里明确「无法发布」（真正拦截仍在 submitTopic） */
const overLimit = computed(() => contentLength.value > CONTENT_LIMIT)

/**
 * 同步计数。
 * 不能在 computed 里直接调 quill.getText()：Quill 的文档不是 Vue 响应式的，
 * 那样算一次就被缓存，用户打字时数字永远不动（这就是原来计数不变的原因）。
 * 这里改用 v-model 绑定的 editor.text（HTML 字符串）作为响应式来源。
 */
function syncCounts() {
    // 空值兜底成空串，避免后面 .length 抛错
    const html = editor.text || ''
    // 字符数直接量 HTML 长度：这才是后端实际收到的量
    contentLength.value = html.length
    // 编辑器实例还没 ready（例如 @ready 之前的首帧）就先只更新字符数，纯文本先记 0
    if (!refEditor.value) {
        plainTextLength.value = 0
        return
    }
    try {
        // getText() 会带上 Quill 的结尾换行，trim 掉后再算，用户看到的字数和输入的字数才一致
        plainTextLength.value = refEditor.value.getQuill().getText().trim().length
    } catch (e) {
        // 极少数情况下 getQuill() 会抛字符串（实例未挂载），这里不能让整页崩掉
        plainTextLength.value = 0
    }
}

// immediate 让首次打开就有数字，而不是等用户敲第一个字才出现
watch(() => editor.text, syncCounts, {immediate: true})

/** 传给 QuillEditor 的静态选项：只建一次，运行期不再变，所以是普通对象 */
const editorOption = {
    modules: {
        // 不再自定义 handlers.image：Quill 2 的工具栏（snow 主题）默认实现就是
        // 弹文件选择框 → 交给 uploader 模块上传，和粘贴/拖拽走同一条路径
        toolbar: {
            container: [
                // 行内格式：加粗/斜体/下划线/删除线/清除格式；clean 会连带去掉图片，不做二次确认
                "bold", "italic", "underline", "strike","clean",
                // 文字颜色与背景色（后端白名单保留 style 上的 color/background）
                {color: []}, {'background': []},
                // 字号档位，false 是「默认字号」这一项
                {size: ["small", false, "large", "huge"]},
                // 标题 1~6 级，false 是普通段落；后端只放行 h1~h6 与 p
                { header: [1, 2, 3, 4, 5, 6, false] },
                // 有序/无序列表与对齐（对齐靠 class ql-align-*，后端要放行 class）
                {list: "ordered"}, {list: "bullet"}, {align: []},
                // 引用、代码块、超链接、图片；图片按钮由 uploader 接管，不会插入 base64
                "blockquote", "code-block", "link", "image",
                // 缩进减一档 / 加一档
                { indent: '-1' }, { indent: '+1' }
            ]
        },
        // 图片缩放与尺寸标签：Resize 给拖动手柄，DisplaySize 显示当前像素
        imageResize: {
            modules: [ 'Resize', 'DisplaySize' ]
        },
        // 上传开始/结束都切 editor.uploading：粘贴、拖拽、按钮三条入口共用，所以遮罩一处生效
        uploader: createImageUploader({
            onStart: () => editor.uploading = true,
            onEnd: () => editor.uploading = false
        })
    }
}

/** 提交前本地校验 + 组装 payload：校验顺序按「用户最容易改的优先」排，提示逐条返回而不是一次报全部 */
function submitTopic() {
    // 编辑器实例没挂载成功就没法读正文，直接静默退出（正常不会发生）
    if (!refEditor.value) return
    // 取底层 Quill：root.innerHTML 是「用户实际会提交的内容」，比 v-model 的中间态更接近真相
    const quill = refEditor.value.getQuill()
    // 这里刻意用 innerHTML 而不是 editor.text：确保拿到的是编辑器当下的 DOM，避免 watcher 尚未回填
    const html = quill.root.innerHTML

    // 标题非空（空格也算空），否则后端会以「标题不能为空」打回
    if (!editor.title || !editor.title.trim()) {
        ElMessage.warning('请填写标题！')
        return
    }
    // 标题长度：提示里给出「超出多少」，让用户知道还要删几个字
    if (editor.title.length > TITLE_LIMIT) {
        ElMessage.warning(`标题 ${editor.title.length} 字，超出 ${TITLE_LIMIT} 字上限，请删减 ${editor.title.length - TITLE_LIMIT} 字`)
        return
    }
    // 必须选分类：后端 type 是必填，且分类决定匿名、extra 白名单
    if (!editor.type) {
        ElMessage.warning('请选择一个合适的帖子类型！')
        return
    }
    // 正文纯文本为空就拦：只有一张图片也算有内容，所以判断 getText 而不是 html 长度
    if (!quill.getText().trim()) {
        ElMessage.warning('内容不能为空！')
        return
    }
    // 后端校验的是提交内容本身的字符数（含标签与图片地址）。
    // 原来用纯文本长度判断会漏挡：格式多、图片多的帖子会被后端打回，
    // 而用户只看到一句笼统的“请求参数有误”。
    if (html.length > CONTENT_LIMIT) {
        ElMessage.warning(`内容过长：当前 ${html.length} 字符，超出上限 ${CONTENT_LIMIT} 字符，请删减约 ${html.length - CONTENT_LIMIT} 字符（图片与格式同样占用额度）`)
        return
    }

    // 组装 payload：字段名与后端 TopicPostVO 对齐，多传的字段会被忽略但不该乱塞
    const data = {
        title: editor.title,
        // 下拉框现在绑定的是整个类型对象，后端要的是分类 id（整数）
        type: editor.type ? editor.type.id : null,
        content: html,
        // 失物招领/校园活动的结构化字段；其他类型后端会忽略
        extra: {...editor.extra}
    }
    // 编辑态补 id 并抛 update；新建态抛 submit，两条链路互斥，不会同一次既建又改
    if (isEditMode.value) {
        data.id = props.editTopic.id
        emit('update', data)
    } else {
        emit('submit', data)
    }
    // 父组件据此分叉：update 走编辑接口、submit 走发帖接口，请求都不在这里发
}
</script>

<template>
    <div>
        <!-- 受控抽屉：不写 v-model，关闭只抛事件，避免点遮罩关掉后 props.show 还是 true -->
        <el-drawer :model-value="show"
                   direction="btt"
                   :close-on-click-modal="false"
                   size="650"
                   @close="emit('close')">
            <!-- 自定义头部：标题随模式切换，下面一行是固定提示，不放操作按钮 -->
            <template #header>
                <div>
                    <!-- 同一个抽屉两用，用 isEditMode 决定文案，避免开两个组件实例 -->
                    <div style="font-weight: bold">
                        {{ isEditMode ? '编辑帖子' : '发表新的帖子' }}
                    </div>
                    <div style="font-size: 13px">
                        发表内容之前，请遵守相关法律法规，不要出现骂人等不文明行为。
                    </div>
                    <!-- 上面是固定的合规提示，不随分类变化；分类自己的说明文字在下拉框下方 -->
                </div>
            </template>
            <!-- 第一行：左侧固定 150px 放类型下拉，右侧 flex:1 吃掉剩余宽度放标题 -->
            <div style="display: flex;gap: 10px">
                <div style="width: 150px">
                    <!-- value-key="id" 是关键：绑定的是对象，没有 value-key 时 Element 会用 === 比对象，回填永远匹配不上 -->
                    <el-select placeholder="选择主题类型..." v-model="editor.type"
                               value-key="id" :disabled="!editor.types.length">
                        <!-- 选中项前面显示对应颜色，收起状态也能看出分类 -->
                        <template #prefix>
                            <color-dot v-if="selectedType" :color="selectedType.color"/>
                        </template>
                        <!-- 这里 filter(id > 0) 过滤掉 store 里 id=0 的「全部」伪分类，它只能用于筛选不能用于发布 -->
                        <el-option v-for="item in editor.types.filter(type => type.id > 0)" :key="item.id"
                                   :value="item" :label="item.name">
                            <!-- 自定义选项：颜色圆点 + 名称，比默认纯文字更容易区分分类 -->
                            <div class="type-option">
                                <color-dot :color="item.color"/>
                                <span class="type-option-name">{{ item.name }}</span>
                            </div>
                        </el-option>
                        <!-- 选项 = 圆点 + 分类名，配色与列表卡片上的分类标签同源（ColorDot 读 item.color） -->
                    </el-select>
                </div>
                <!-- 标题框：maxlength 只是前端软限制，真正的拦截在 submitTopic 里再判一次 -->
                <div style="flex: 1">
                    <el-input v-model="editor.title" placeholder="请输入帖子标题..." :prefix-icon="Document"
                              style="height: 100%" maxlength="30"/>
                </div>
            </div>
            <!-- 分类说明行：未选时给一句引导，选中后显示后台维护的分类描述 -->
            <div class="type-desc">
                <color-dot v-if="selectedType" :color="selectedType.color"/>
                <span>{{ selectedType ? selectedType.desc : '请在上方选择一个帖子类型' }}</span>
            </div>
            <!-- 结构化字段区：只有失物招领/校园活动有内容，其他分类整块不渲染，避免留空白 -->
            <div v-if="extraFields.length" class="extra-fields">
                <!-- 按 extraFields 动态生成，两列网格；:key 用字段键而不是索引，切分类时不会复用错输入框 -->
                <div v-for="field in extraFields" :key="field.key" class="extra-field">
                    <span class="extra-label">{{ field.label }}</span>
                    <!-- datetime 字段用日期时间选择器，value-format 直接产出后端口径的字符串，省掉时区换算 -->
                    <el-date-picker v-if="field.datetime"
                                    v-model="editor.extra[field.key]"
                                    type="datetime"
                                    value-format="YYYY-MM-DD HH:mm"
                                    :placeholder="field.placeholder"
                                    style="width: 100%"/>
                    <!-- 其余扩展字段都是短文本，v-else 走单行输入；120 字与后端截断长度对齐 -->
                    <el-input v-else v-model="editor.extra[field.key]"
                              :placeholder="field.placeholder" maxlength="120"/>
                </div>
            </div>
            <!-- 编辑区高度随是否有额外字段切换，保证整个抽屉高度稳定、按钮不被挤出视口 -->
            <div :style="{marginTop: '10px', height: (extraFields.length ? 340 : 440) + 'px', overflow: 'hidden', borderRadius: '5px'}"
                 v-loading="editor.uploading"
                 element-loading-text="正在上传图片，请稍后...">
                <!-- content-type=html 与后端 ContentSanitizer 同语义；@ready 补一次计数，否则初始字数不显示 -->
                <quill-editor v-model:content="editor.text" style="height: calc(100% - 45px)"
                              content-type="html" ref="refEditor"
                              @ready="syncCounts"
                              placeholder="今天想分享点什么呢？" :options="editorOption"/>
            </div>
            <!-- 底部：左边计数条、右边提交按钮，计数颜色随 nearLimit/overLimit 三档变化 -->
            <div style="display: flex;justify-content: space-between;margin-top: 5px">
                <div style="font-size: 13px"
                     :style="{color: overLimit ? 'var(--el-color-danger)' : (nearLimit ? 'var(--el-color-warning)' : 'grey')}">
                    <!-- 主计数给用户看的是纯文本字数，与标题右侧的「最大支持」口径一致 -->
                    <div>当前字数 {{ plainTextLength }}（最大支持 {{ CONTENT_LIMIT }} 字）</div>
                    <!-- 接近上限才追加这一行：此时纯文本字数已经不能反映真实配额，必须换成字符数 -->
                    <div v-if="nearLimit" style="font-size: 12px;margin-top: 2px">
                        含格式与图片共 {{ contentLength }} / {{ CONTENT_LIMIT }} 字符{{ overLimit ? '，已超出上限，无法发布' : '，已接近上限' }}
                    </div>
                </div>
                <div>
                    <!-- 文案随模式切换；按钮本身不做 loading，提交中由父组件的列表刷新来体现 -->
                    <el-button type="success" :icon="Check" @click="submitTopic" plain>
                        {{ isEditMode ? '保存修改' : '立即发表主题' }}
                    </el-button>
                    <!-- 右列只有这一个按钮，外层 div 撑开只为和左侧计数区两端对齐 -->
                </div>
            </div>
        </el-drawer>
    </div>
</template>

<style scoped>
/* 下拉选项行：圆点与文字水平居中对齐 */
.type-option {
    display: flex;
    align-items: center;
    gap: 10px;
}

/* 选项名称可伸缩并单行省略，长分类名不会把下拉框撑宽 */
.type-option-name {
    flex: 1;
    overflow: hidden;
    text-overflow: ellipsis;
}

/* 分类说明行：min-height 占位，切换分类时说明文字有无都不会把下方编辑区顶动 */
.type-desc {
    display: flex;
    align-items: center;
    gap: 6px;
    margin-top: 5px;
    min-height: 18px;
    /* 固定 18px 最小高度：没有描述文字时这块也不塌，下面表单不会因换分类而跳动 */
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 结构化字段区：两列网格，浅灰底把它和正文编辑区在视觉上分开 */
.extra-fields {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 8px 12px;
    /* 两列等宽：扩展字段成对出现（开始/结束时间、地点/主办方），12px 列间距略大于行间距更好读 */
    margin-top: 10px;
    padding: 10px;
    border-radius: 6px;
    background: var(--el-fill-color-lighter);
}

/* 单行字段：标签固定宽度左对齐，输入框吃掉剩余空间 */
.extra-field {
    display: flex;
    align-items: center;
    gap: 8px;
}

/* 字段标签不参与压缩，宽度统一 56px 让两列输入框左边缘对齐 */
.extra-label {
    flex: none;
    width: 56px;
    /* flex: none + 固定宽度：标签不参与伸缩，网格里各字段的输入框左边缘才能对齐 */
    font-size: 13px;
    color: var(--el-text-color-secondary);
    text-align: right;
}

/* 抽屉固定在 800px 并水平居中：Element 默认贴边全宽，宽屏下正文行太长 */
:deep(.el-drawer) {
    width: 800px;
    margin: auto;
    border-radius: 10px 10px 0 0;
}
/* 头部默认有较大下边距，这里清零，避免第一行表单与提示文案之间空一大块 */
:deep(.el-drawer__header) {
    margin: 0;
}
/* 工具栏上圆角、容器下圆角：拼起来像一个整体输入框 */
:deep(.ql-toolbar) {
    border-radius: 5px 5px 0 0;
    border-color: var(--el-border-color);
}
/* 工具栏与编辑区各留半圆角，拼起来才是一个整体卡片；边框色跟 Element 主题变量走，不改深色模式表现 */
:deep(.ql-container) {
    border-radius: 0 0 5px 5px;
    border-color: var(--el-border-color);
}
/* 占位文案用 Element 的 placeholder 色且不斜体：Quill 默认斜体与站内其它输入框不一致 */
:deep(.ql-editor.ql-blank::before){
    color: var(--el-text-color-placeholder);
    font-style: normal;
}
/* 正文 14px 与站内正文一致，Quill 默认的 13px 偏小 */
:deep(.ql-editor) {
    font-size: 14px;
}
</style>
