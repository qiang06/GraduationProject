package com.myproject.controller;

import com.myproject.entity.RestBean;
import com.myproject.entity.vo.request.CreateCommentVO;
import com.myproject.entity.vo.request.CreateTopicVO;
import com.myproject.entity.vo.request.UpdateTopicVO;
import com.myproject.entity.vo.response.CityVO;
import com.myproject.entity.vo.response.AnnouncementVO;
import com.myproject.entity.vo.response.CommentPageVO;
import com.myproject.entity.vo.response.CommentVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.entity.vo.response.TopicDetailVO;
import com.myproject.entity.vo.response.TopicPreviewVO;
import com.myproject.entity.vo.response.TopicTopVO;
import com.myproject.entity.vo.response.TopicTypeVO;
import com.myproject.entity.vo.response.WeatherVO;
import com.myproject.service.CommentService;
import com.myproject.service.AnnouncementService;
import com.myproject.service.TopicPostService;
import com.myproject.service.TopicService;
import com.myproject.service.WeatherService;
import com.myproject.utils.Const;
import com.myproject.utils.ControllerUtils;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import java.util.*;


/**
 * 论坛前台接口入口（{@code /api/forum}），需要登录。
 * <p>
 * 聚合五块内容：论坛公告、天气（和风 API + Redis 缓存 1 小时）、分类、帖子（列表/详情/发帖/编辑/
 * 收藏/置顶/状态）与评论。Controller 只负责取参、把 {@code request.getAttribute(Const.ATTR_USER_ID)}
 * 里的 uid 传给 Service，并把 Service 返回的错误字符串转成 {@link com.myproject.entity.RestBean}；
 * 「只有作者能改/删」「管理员例外」等判断都在各自的 Service 里。
 * <p>
 * 天气相关接口的缓存与 GZIP 解压在 {@code WeatherServiceImpl}，城市检索返回最多 10 条（AGENTS.md 坑 7）。
 */
@Validated
@RestController
@RequestMapping("/api/forum")
public class ForumController {
	
	// 天气业务门面：三个查询分别按坐标、按和风城市 ID、按关键词；缓存与 GZIP 解压都在实现类里
	@Resource
	WeatherService service;
	
	// 帖子读侧：分类列表、帖子分页、详情、我的收藏、置顶
	@Resource
	TopicService topicService;

	// 帖子写侧：发帖、编辑、删除、状态流转，含限流与列表缓存失效
	@Resource
	TopicPostService topicPostService;

	// 评论：建评论（含多级回复）、顶层分页建树、删整棵子树
	@Resource
	CommentService commentService;

	// 论坛公告：单行配置，后台编辑、前台帖子广场卡片展示
	@Resource
	AnnouncementService announcementService;

	// 把 Service 返回的「错误信息字符串」包成 RestBean：null 成功、非 null 转 400
	@Resource
	ControllerUtils utils;
	
	
	/**
	 * 论坛公告：帖子广场右上角卡片展示，内容由管理员在后台维护
	 */
	@GetMapping("/announcement")
	public RestBean<AnnouncementVO> announcement(){
		// 公告是单行配置（id 固定 1），current() 内部有兜底不会返回 null，所以这里不判空
		return RestBean.success(announcementService.current());
	}
	
	
	/**
	 * 按经纬度取天气。
	 * 
	 * @param longitude 经度，来自浏览器定位；不做范围校验，和风会自己拒
	 * @param latitude  纬度，同上
	 * @return 成功带 WeatherVO；拿不到（key 为空、超时、和风错误码）返回 400
	 */
	@GetMapping("/weather")
	public RestBean<WeatherVO> weather(double longitude, double latitude){
		// 真正发 HTTP 请求的地方：RestTemplate 3s 连接 / 5s 读取，失败统一返回 null 而不抛异常
		WeatherVO vo = service.fetchWeather(longitude, latitude);
		// null 表示取天气失败，给前端一句可读提示；否则透传已解压的 WeatherVO
		return vo == null ?
				RestBean.failure(400, "获取地理位置信息与天气失败，请联系管理员！") : RestBean.success(vo);
	}

	/**
	 * 按和风城市 ID 取天气：浏览器定位不可用或定位到错误城市时，前端可手动选城市
	 */
	@GetMapping("/weather/city")
	public RestBean<WeatherVO> weatherByCity(@RequestParam String id){
		// 城市 ID 直接拼进 URL 查询，不在这里校验格式；查不到就是 null
		WeatherVO vo = service.fetchWeatherById(id);
		// 取不到（ID 非法或和风限流）回 400，前端 toast 后提示用户重新选城市
		return vo == null ?
				RestBean.failure(400, "获取该城市天气失败，请稍后重试") : RestBean.success(vo);
	}

	/**
	 * 按城市名/拼音检索城市，供前端「切换城市」下拉使用
	 */
	@GetMapping("/weather/search")
	public RestBean<List<CityVO>> searchCity(@RequestParam String keyword){
		// 结果最多 10 条（Service 里截断），空数组代表没有匹配城市、不算错误，所以固定回 success
		return RestBean.success(service.searchCities(keyword));
	}
	
	/**
	 * 分类列表。
	 * 
	 * @return 全部分类（id/code/anonymous/color），前端用它染色、判断匿名与发帖可选类型
	 */
	@GetMapping("/types")
	public RestBean<List<TopicTypeVO>> listTypes(){
		// 整条链：查实体 → 反射转 VO → 收集成 List；一次性遍历，不落中间集合，列表很小（十几个分类）
		return RestBean.success(topicService
				.listTypes()
				.stream()
				.map(type -> type.asViewObject(TopicTypeVO.class))
				.toList());
	}

	/**
	 * 发帖。
	 * 
	 * 正文经 ContentSanitizer 白名单过滤；失物招领/校园活动等扩展字段按 EXTRA_KEYS 取值并截断到 120 字；
	 * 业务级限流 10 秒一次，禁言/封禁账号直接拒。
	 * 
	 * @param vo      标题、正文、分类、extra
	 * @param request 从中取 JwtAuthorizeFilter 写入的 uid
	 * @return 成功 200；被禁言、超频、分类非法等返回 400 与具体原因
	 */
	@PostMapping("/create")
	public RestBean<Void> createTopic(@RequestBody @Valid CreateTopicVO vo,
	                                   HttpServletRequest request) {
		// uid 只从 request attribute 取：前端传来的 uid 一律不信，否则可伪造成别人发帖
		int uid = (int) request.getAttribute(Const.ATTR_USER_ID);
		// Service 返回 null 表示成功、非 null 是失败原因，由 utils 统一翻译成 RestBean
		return utils.messageHandle(() -> topicPostService.createTopic(uid, vo));
	}

	/**
	 * 帖子分页查询。
	 * 
	 * @param page     页码，从 1 开始
	 * @param size     每页条数，1~50
	 * @param type     分类 id，null 表示全部；与 typeCode 二选一
	 * @param typeCode 分类 code（lost/activity/confession），null 表示不用
	 * @param keyword  标题关键词，null 表示不过滤
	 * @return 分页结果；按这些参数缓存 2 分钟（topic:preview:）
	 */
	@GetMapping("/list")
	public RestBean<PageVO<TopicPreviewVO>> listTopics(@RequestParam(defaultValue = "1") @Min(1) int page,
	                                                  @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
	                                                  @RequestParam(required = false) Integer type,
	                                                  @RequestParam(required = false) String typeCode,
	                                                  @RequestParam(required = false) String keyword) {
		// 五个条件原样交给 Service；缓存 key 由它们拼成，以后加参数必须同步改 key，否则不同筛选会读到同一份缓存
		return RestBean.success(topicPostService.listTopics(page, size, type, typeCode, keyword));
	}

	/**
	 * 我的收藏：按收藏时间倒序
	 */
	@GetMapping("/collects")
	public RestBean<List<TopicPreviewVO>> collects(@RequestAttribute(Const.ATTR_USER_ID) int uid) {
		// 个人收藏量级小，不分页一次返回；查询会排除已被管理员屏蔽的帖子
		return RestBean.success(topicPostService.listCollects(uid));
	}

	/**
	 * 置顶帖子，最多 10 条
	 */
	@GetMapping("/top")
	public RestBean<List<TopicTopVO>> topTopics() {
		// 条数上限写在 SQL 的 limit 里：标了 top 但排在 10 条之后的帖子不会出现
		return RestBean.success(topicPostService.listTopTopics());
	}

	/**
	 * 帖子详情。
	 * 
	 * 屏蔽帖（invisible=1）对非作者、非管理员一律当作不存在；锁定帖仍可查看，只是不能再评论或编辑。
	 * 
	 * @param id 帖子 id
	 * @return 详情；作者信息已按隐私开关过滤，匿名分类对非作者隐藏 uid
	 */
	@GetMapping("/detail")
	public RestBean<TopicDetailVO> detail(@RequestParam @Min(1) int id,
	                                       @RequestAttribute(Const.ATTR_USER_ID) int uid,
	                                       Authentication authentication) {
		// 从 SecurityContext 的权限判断是否管理员：JwtAuthorizeFilter 每个请求都用库里的 role 重建过权限，所以后台改角色立即生效（坑 15）
		boolean admin = authentication != null && authentication.getAuthorities().stream()
				.anyMatch(a -> ("ROLE_" + Const.ROLE_ADMIN).equals(a.getAuthority()));
		// admin 标志决定能否看到被屏蔽贴，以及匿名帖里的 uid 是否保留给当前用户
		TopicDetailVO vo = topicPostService.getTopicDetail(id, uid, admin);
		// null 覆盖三种情况：不存在、已删除、对当前用户屏蔽；对外统一说「帖子不存在」，不泄露审核状态
		return vo == null ?
				RestBean.failure(400, "帖子不存在") : RestBean.success(vo);
	}

	/**
	 * 编辑帖子。
	 * 
	 * 仅作者本人；locked=1 之后作者也不能改；改完要清 topic:preview: 缓存，否则列表上的标题还是旧的（坑 14）。
	 * 
	 * @param vo 含 id 与新的标题、正文、分类、extra
	 */
	@PostMapping("/update")
	public RestBean<Void> updateTopic(@RequestBody @Valid UpdateTopicVO vo,
	                                   HttpServletRequest request) {
		// uid 用于在 Service 里比对作者，非作者一律拒
		int uid = (int) request.getAttribute(Const.ATTR_USER_ID);
		// 失败原因（非作者、已锁定、被禁言）原样作为 400 的提示返回
		return utils.messageHandle(() -> topicPostService.updateTopic(uid, vo));
	}

	/**
	 * 删除帖子。
	 * 
	 * 仅作者；会级联删评论与点赞/收藏记录，并清列表缓存，删除不可恢复。
	 * 
	 * @param body 只含 id 的请求体
	 */
	@PostMapping("/delete")
	public RestBean<Void> deleteTopic(@RequestBody @Valid IdRequest body,
	                                   HttpServletRequest request) {
		// uid 用于作者校验；管理员删帖走 /api/admin/forum/delete，不经过这个接口
		int uid = (int) request.getAttribute(Const.ATTR_USER_ID);
		// id 的合法性已由 IdRequest 上的 @NotNull/@Min 校验，这里直接取用
		return utils.messageHandle(() -> topicPostService.deleteTopic(uid, body.id()));
	}

	/**
	 * 失物招领专用：作者标记「已找回」或撤销
	 */
	@PostMapping("/status")
	public RestBean<Void> updateStatus(@RequestBody @Valid StatusRequest body,
	                                   @RequestAttribute(Const.ATTR_USER_ID) int uid) {
		// status 只允许 open/resolved（record 上的正则已挡）；分类是不是失物招领、是不是作者，都在 Service 里判断
		return utils.messageHandle(() -> topicPostService.updateStatus(uid, body.id(), body.status()));
	}

	/**
	 * 发评论或回复。
	 * 
	 * content 是 Quill 提交的 HTML，服务端 sanitize；纯文本 ≤2000 字、HTML ≤20000 字符；
	 * quote 指向直接父评论，最多 10 层；业务级限流 3 秒一条。
	 * 
	 * @return 成功时 data 里带新评论与最新计数；失败时 400 加提示
	 */
	@PostMapping("/comment")
	public RestBean<Map<String, Object>> createComment(@RequestBody @Valid CreateCommentVO vo,
	                                                    HttpServletRequest request) {
		// uid 既用于鉴权，也用于「不给自己发通知」
		int uid = (int) request.getAttribute(Const.ATTR_USER_ID);
		// Service 用同一个 Map 承载两种结果：成功带评论数据，失败带 error 提示
		Map<String, Object> result = commentService.createComment(uid, vo);
		// 这里不能复用 utils.messageHandle —— 成功时要回数据体，不能只回空的 200
		if (result.containsKey("error")) {
			// 把 error 提出来当 message，前端 defaultFailure 能直接 toast，不用再往里挖一层
			return RestBean.failure(400, (String) result.get("error"));
		}
		// 成功时整个 Map 作为 data 返回，前端据此插入新评论并刷新评论计数
		return RestBean.success(result);
	}

	/**
	 * 顶层评论分页，子回复随所属顶层评论一次返回，方便前端递归建树。
	 * 
	 * 注意 total 是顶层数（用于分页），allTotal 才是含所有回复的总数（标题「评论 (x)」用它，坑 22）。
	 * 
	 * @return 本页顶层评论，每条带 replies 子树
	 */
	@GetMapping("/comments")
	public RestBean<CommentPageVO<CommentVO>> listComments(@RequestParam @Min(1) int tid,
	                                               @RequestParam(defaultValue = "1") @Min(1) int page,
	                                               @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
	                                               @RequestAttribute(Const.ATTR_USER_ID) int uid) {
		// 匿名帖里服务端会把楼主的评论对别人显示成「匿名同学」，所以必须把 uid 传进去
		return RestBean.success(commentService.listComments(tid, page, size, uid));
	}

	/**
	 * 删除评论。
	 * 
	 * 评论作者或楼主本人可删；删父评论会连整棵子树一起删，没有软删除（坑 20）。
	 * 
	 * @param body 只含 id 的请求体
	 */
	@PostMapping("/comment-delete")
	public RestBean<Void> deleteComment(@RequestBody @Valid IdRequest body,
	                                     HttpServletRequest request) {
		// uid 用于「评论作者或楼主」这一判断，管理员不在这个接口里删评论
		int uid = (int) request.getAttribute(Const.ATTR_USER_ID);
		// 无权、已删除等失败原因直接作为提示返回
		return utils.messageHandle(() -> commentService.deleteComment(uid, body.id()));
	}

	/**
	 * 删除类接口的请求体，统一校验 id 合法性
	  * @param id 目标主键；缺失或小于 1 时由 Bean Validation 拦下，返回中文提示
	 */
	public record IdRequest(@NotNull @Min(1) Integer id) {
	}

	// 状态请求体：id 定位帖子，status 只接受 open/resolved，其他字符串在校验阶段就被拒
	public record StatusRequest(@NotNull @Min(1) Integer id,
	                            @NotNull @Pattern(regexp = "(open|resolved)") String status) {
	}
}
