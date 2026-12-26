package example.otlp;

import io.opentelemetry.api.trace.Span;
import tech.smartboot.feat.cloud.AsyncResponse;
import tech.smartboot.feat.cloud.RestResult;
import tech.smartboot.feat.cloud.annotation.Controller;
import tech.smartboot.feat.cloud.annotation.PathParam;
import tech.smartboot.feat.cloud.annotation.RequestMapping;
import tech.smartboot.feat.cloud.annotation.RequestMethod;
import tech.smartboot.feat.core.common.HttpStatus;
import tech.smartboot.feat.core.common.exception.HttpException;

import java.util.concurrent.CompletableFuture;

@Controller("orders")
public class OrdersController {
    @RequestMapping(value = "/{id}", method = RequestMethod.GET)
    public String order(@PathParam("id") String id) {
        return Span.current().getSpanContext().getTraceId() + ":" + id;
    }

    @RequestMapping(value = "/async/{id}", method = RequestMethod.GET)
    public AsyncResponse async(@PathParam("id") String id) {
        AsyncResponse response = new AsyncResponse();
        CompletableFuture.runAsync(() -> {
            delay();
            response.complete(RestResult.ok(id));
        });
        return response;
    }

    @RequestMapping(value = "/async-error", method = RequestMethod.GET)
    public AsyncResponse asyncError() {
        AsyncResponse response = new AsyncResponse();
        CompletableFuture.runAsync(() -> {
            delay();
            response.getFuture().completeExceptionally(new IllegalStateException("test error"));
        });
        return response;
    }

    private static void delay() {
        try {
            Thread.sleep(80);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @RequestMapping(value = "/error", method = RequestMethod.GET)
    public String error() {
        throw new IllegalStateException("test error");
    }

    @RequestMapping(value = "/missing", method = RequestMethod.GET)
    public String missing() {
        throw new HttpException(HttpStatus.NOT_FOUND);
    }
}
