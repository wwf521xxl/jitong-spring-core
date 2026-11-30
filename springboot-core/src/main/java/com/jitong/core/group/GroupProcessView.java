package com.jitong.core.group;

public record GroupProcessView(String name, boolean enabled) {

    public static GroupProcessView of(GroupProcess process) {
        return new GroupProcessView(process.getProcessName(), process.isEnabled());
    }
}
