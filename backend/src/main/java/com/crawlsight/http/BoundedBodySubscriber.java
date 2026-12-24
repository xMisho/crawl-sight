package com.crawlsight.http;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

final class BoundedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
    private final HttpResponse.BodySubscriber<byte[]> body =
            HttpResponse.BodySubscribers.ofByteArray();
    private final int limit;
    private int remaining;
    private Flow.Subscription subscription;
    private boolean rejected;

    BoundedBodySubscriber(int limit) {
        this.limit = limit;
        remaining = limit;
    }

    @Override
    public CompletionStage<byte[]> getBody() {
        return body.getBody();
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        this.subscription = subscription;
        body.onSubscribe(subscription);
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
        if (rejected) {
            return;
        }
        for (ByteBuffer buffer : buffers) {
            if (buffer.remaining() > remaining) {
                rejected = true;
                subscription.cancel();
                body.onError(new IOException("HTTP response body exceeds " + limit + " bytes."));
                return;
            }
            remaining -= buffer.remaining();
        }
        body.onNext(buffers);
    }

    @Override
    public void onError(Throwable error) {
        if (!rejected) {
            body.onError(error);
        }
    }

    @Override
    public void onComplete() {
        if (!rejected) {
            body.onComplete();
        }
    }
}
