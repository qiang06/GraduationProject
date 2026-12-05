package com.myproject.controller;

import com.myproject.entity.RestBean;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 调用方 IP 查询（前端首页底部展示）。
 * <p>
 * 注意：这里返回的是**请求头里声称的** IP，可以伪造，只用于展示，绝不能当安全依据。
 * 限流（{@code FlowLimitingFilter}）取 IP 是另一套逻辑，并且只有 {@code spring.web.flow.trust-proxy=true}
 * 时才信 {@code X-Forwarded-For}。
 *
 * <p>在本项目里的位置：属于「辅助类」Controller，既不需要登录也不写业务库，
 * 所以它没有被 {@code SecurityConfiguration} 的 {@code requestMatchers} 特别声明，
 * 而是跟着「除 {@code /api/admin/**} 外都需要 ROLE_user」的规则走（前端只在登录后的首页调用它）。
 *
 * <p>设计取舍：宁可直接回显解析出来的字符串，也不做 IP 归属地/格式校验 ——
 * 反代链路上真实值本来就不可全信，多做校验只会让内网演示环境多出无意义的 400。
 */
@RequestMapping("/api/ip")
@RestController
@CrossOrigin(origins = "*") // 允许所有跨域请求
public class IpController {
	
	/** 返回 {@code {ip, message}}；IPv6 本机回环统一显示成 127.0.0.1，避免前端展示成 ::1 */
	@GetMapping(produces = "application/json")
	public RestBean<Map<String, String>> getClientIpAddress(HttpServletRequest request) {
		// 使用LinkedHashMap保持顺序
		// 用 LinkedHashMap 而不是 Map.of：一是要按 ip、message 的固定顺序输出（Map.of 的迭代顺序不保证），
		// 二是要允许 ip 为 null 时不至于抛 NPE
		Map<String, String> response = new LinkedHashMap<>();
		
		// 获取IP地址
		// 走下面的私有方法：先看反代头，再退回 socket 的对端地址
		String ip = getClientIp(request);
		
		// 处理IPv6本地地址
		// 本机开双栈时 Tomcat 的 remoteAddr 是 IPv6 回环，直接给前端看会是一串 ::1，统一换成 IPv4 写法
		if ("0:0:0:0:0:0:0:1".equals(ip) || "::1".equals(ip)) {
			// 展开写法与压缩写法都要判，不同 JDK 与容器环境下两种形式都出现过
			ip = "127.0.0.1";
		}
		
		// 装进响应体：ip 是解析结果，message 固定英文串，前端只取 ip 展示，message 仅作调试
		response.put("ip", ip);
		// 固定成功提示，保持与本项目其他接口一致的「有 message 字段」风格
		response.put("message", "Successfully retrieved client IP address");
		
		// 统一用 RestBean.success 包一层，前端 net/index.js 会按 code=200 判断成功
		return  RestBean.success(response);
	}
	
	/** 按常见反代头的优先级依次取第一个有效值，全都没有才退回 socket 的 remoteAddr */
	private String getClientIp(HttpServletRequest request) {
		// 候选头顺序就是优先级：Nginx 默认写 X-Forwarded-For，紧随其后的是各类历史网关的自定义头
		String[] headers = {
				// 标准反代头，值可能是「客户端, 代理1, 代理2」的逗号列表，后面会再拆
				"X-Forwarded-For",
				// Apache mod_proxy 的写法
				"Proxy-Client-IP",
				// WebLogic 等中间件的写法
				"WL-Proxy-Client-IP",
				// 部分老网关把 HTTP_ 前缀直接写进头名
				"HTTP_CLIENT_IP",
				// 同上，另一种历史命名
				"HTTP_X_FORWARDED_FOR"
		};
		
		// 初值给 null 而不是空串：下面 isValidIp 对 null 和空串一视同仁，给 null 更能表达「还没取到」
		String ip = null;
		
		// 检查所有可能的代理头部
		for (String header : headers) {
			// 逐个尝试取值，取到第一个「看起来有效」的就停，避免后面的头把前面更权威的值覆盖掉
			ip = request.getHeader(header);
			// 命中有效值立即跳出循环，剩下的头不再读
			if (isValidIp(ip)) {
				// break 只跳出循环，ip 变量保留本次的值，供后面拆逗号列表用
				break;
			}
		}
		
		// 如果所有代理头部都无效，使用remoteAddr
		// 走到这里说明五个头全是 null/空/unknown，只能相信 TCP 连接的对端地址（可能是反代或网关的 IP）
		if (!isValidIp(ip)) {
			// 注意：这里是直连对端，若前面有反代则拿到的是反代 IP，仅供展示无妨
			ip = request.getRemoteAddr();
		}
		
		// 处理多个IP的情况（如X-Forwarded-For: client, proxy1, proxy2）
		// 只要值里出现逗号就按列表处理，取第一个通过校验的，即最靠近客户端的那一跳
		if (ip != null && ip.contains(",")) {
			// 流式三段：先按逗号切分，再逐项去空白，再过滤掉空项与 unknown，最后取首个
			ip = Arrays.stream(ip.split(","))
					// 反代拼出来的列表常带空格，不去掉会导致 " 1.2.3.4" 这样的脏值直接展示出去
					.map(String::trim)
					// 过滤空段与 unknown（部分反代取不到真实 IP 时会填 unknown）
					.filter(this::isValidIp)
					// 取第一个有效项，也就是最初的客户端地址
					.findFirst()
					// 整条列表都无效时（例如只有 ",,"），退回 socket 对端，保证不返回 null
					.orElse(request.getRemoteAddr());
		}
		
		// 返回解析结果；理论上不会是 null（兜底用了 remoteAddr），但调用方仍按「可能为 null」处理
		return ip;
	}
	
	/** 只排除 null / 空串 / "unknown"（部分反代取不到真实 IP 时会填 unknown），不做格式校验 */
	private boolean isValidIp(String ip) {
		// 三个条件同时满足才算有效：非 null、非空串、不是 unknown（忽略大小写，有反代写 UNKNOWN）
		return ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip);
	}
	
}
