/*
 *  Copyright (C) [2024] smartboot [zhengjunweimail@163.com]
 *
 *  企业用户未经smartboot组织特别许可，需遵循Apache-2.0开源协议合理合法使用本项目。
 *
 *   Enterprise users are required to use this project reasonably
 *   and legally in accordance with the Apache-2.0 open source agreement
 *  without special permission from the smartboot organization.
 */

package tech.smartboot.feat.core.client.stream;

import tech.smartboot.feat.core.client.HttpResponse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * Buffers a single response body as bytes.
 */
public class BytesStream implements Stream {
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

    private final int maxLength;

    public BytesStream() {
        this(Integer.MAX_VALUE);
    }

    public BytesStream(int maxLength) {
        if (maxLength < 0) {
            throw new IllegalArgumentException("negative response limit");
        }
        this.maxLength = maxLength;
    }

    @Override
    public void stream(HttpResponse response, byte[] bytes, boolean end) throws IOException {
        if (bytes.length > maxLength - buffer.size()) {
            throw new IOException("response body exceeds " + maxLength + " bytes");
        }
        buffer.write(bytes);
    }

    public byte[] body() {
        return buffer.toByteArray();
    }
}
