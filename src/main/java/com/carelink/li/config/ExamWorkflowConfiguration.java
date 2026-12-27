package com.carelink.li.config;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ExamAssignRequest;
import com.carelink.li.dto.ExamAssignResponse;
import com.carelink.li.service.*;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import java.lang.reflect.Method;

/** 在唯一的共享服务入口衔接本地访问控制，不另注册 AI 路由或复制 AI 服务。 */
@Configuration(proxyBeanMethods=false)
public class ExamWorkflowConfiguration {
    @Bean
    @org.springframework.context.annotation.Role(org.springframework.beans.factory.config.BeanDefinition.ROLE_INFRASTRUCTURE)
    public static DefaultPointcutAdvisor examWorkflowBoundary(ObjectProvider<ExamWorkflowGuard> guard) {
        var match = new StaticMethodMatcherPointcut() {
            @Override public boolean matches(Method method, Class<?> type) {
                return (ExamAssignService.class.isAssignableFrom(type) && method.getName().equals("assign"))
                    || (DiagnosisAdviceService.class.isAssignableFrom(type) && method.getName().equals("getOrGenerate"));
            }
        };
        MethodInterceptor boundary = call -> {
            if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs))
                throw new BizException(ErrorCode.UNAUTHORIZED);
            var request = attrs.getRequest();
            var args = call.getArguments();
            if (call.getMethod().getName().equals("assign")) {
                return guard.getObject().assign(request.getHeader("Authorization"), (String)args[0],
                        (ExamAssignRequest)args[1], () -> invokeAssignment(call));
            }
            guard.getObject().requireOrder(request,(String)args[0]);
            return call.proceed();
        };
        var advisor = new DefaultPointcutAdvisor(match,boundary);
        advisor.setOrder(10);
        return advisor;
    }

    private static ExamAssignResponse invokeAssignment(MethodInvocation call) {
        try {
            return (ExamAssignResponse)call.proceed();
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("分诊失败",e);
        }
    }
}
