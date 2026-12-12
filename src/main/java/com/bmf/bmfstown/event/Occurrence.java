package com.bmf.bmfstown.event;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 玩法的业务入口，供构建期事件目录检索。实际影响、成功判定和先后顺序取自方法体。
 * 不自动调用、不注册监听器、不改变存档键。
 */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.METHOD)
public @interface Occurrence {
    /** 稳定导航名，通常为「领域.动作」。 */
    String value();

    /** 跨帧、排期或持久化后继续处理的上游入口；普通同步调用由源码直接追踪。 */
    String[] resumes() default {};

    /** 同一生命周期的不同观察点，分组不表示顺序或因果。 */
    String topic() default "";
}
