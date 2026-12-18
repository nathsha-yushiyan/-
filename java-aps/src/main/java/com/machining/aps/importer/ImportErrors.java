package com.machining.aps.importer;

import com.machining.aps.common.ApiException;

final class ImportErrors {
    private ImportErrors() {
    }

    static ApiException badRequest(String message) {
        return ApiException.badRequest(message);
    }

    static ApiException notFound(String message) {
        return ApiException.notFound(message);
    }

    static ApiException conflict(String code, String message) {
        return ApiException.conflict(code, message);
    }
}
