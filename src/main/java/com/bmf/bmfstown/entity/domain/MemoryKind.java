package com.bmf.bmfstown.entity.domain;

/**
 * 记忆两套（决策 #116 ⑥）：事件声明里显式区分"铭记"与"印象"。
 *
 * <ul>
 *   <li>{@link #FIRM}：累计→固化→永久（如挨饿/缺觉），走 {@code MemoryState.addProgress}；</li>
 *   <li>{@link #IMPRESSION}：随日衰减的浅层印象（如吃到爱吃的），走 {@code MemoryState.addImpression}。</li>
 * </ul>
 *
 * <p>由 {@link EventSpec} 声明，{@link Events} 在事件成功后执行相应写入。
 */
public enum MemoryKind {
    FIRM,
    IMPRESSION
}