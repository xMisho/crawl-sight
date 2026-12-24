package com.crawlsight.api;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ApiErrorController implements ErrorController {
    @RequestMapping("/error")
    public ResponseEntity<ApiError> error(HttpServletRequest request) {
        Object originalStatus = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status =
                originalStatus instanceof Integer code && code >= 400 && code <= 599 ? code : 404;
        ApiError body =
                switch (status) {
                    case 400 -> new ApiError("BAD_REQUEST", "The request was invalid.");
                    case 404 -> new ApiError("NOT_FOUND", "No endpoint matches this request.");
                    case 405 ->
                            new ApiError(
                                    "METHOD_NOT_ALLOWED",
                                    "The method is not supported for this endpoint.");
                    case 406 ->
                            new ApiError(
                                    "NOT_ACCEPTABLE", "This endpoint returns application/json.");
                    case 415 ->
                            new ApiError(
                                    "UNSUPPORTED_MEDIA_TYPE",
                                    "The request media type is not supported.");
                    default ->
                            status >= 500
                                    ? new ApiError(
                                            "SERVER_ERROR",
                                            "The server could not complete the request.")
                                    : new ApiError(
                                            "REQUEST_REJECTED",
                                            "The request could not be accepted.");
                };
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    public record ApiError(String code, String message) {}
}
