package com.sse.library.document;

import java.math.BigInteger;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.sse.library.user.UserViews;

public final class DocumentViews {
    private DocumentViews() {}

    public record Detail(UserViews.DocumentBrief infoBrief, String bookISBN, String author,
                         UserViews.UserBrief uploader, @JsonProperty("URL") String url,
                         @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("downloadURL") String downloadUrl,
                         List<String> tags, String introduction, String createYear, List<PostBrief> postList) {}

    public record PostBrief(long commentCount, String content, long likeCount, BigInteger postId,
                            long collectCount, String senderAvatar, BigInteger senderId, String senderName,
                            String sendTime, String title) {}
}
