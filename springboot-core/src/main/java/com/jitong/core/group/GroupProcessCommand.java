package com.jitong.core.group;

import java.util.List;

/** 只传需要开合报的工序名；未列出的工序会被置为禁用。 */
public record GroupProcessCommand(List<String> names) {
}
