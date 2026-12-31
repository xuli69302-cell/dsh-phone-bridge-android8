package com.dsh.phonebridge27;

final class CmdException extends Exception {
    final String code;
    CmdException(String code, String message) {
        super(message);
        this.code = code;
    }
}