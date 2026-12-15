package com.shanyangcode.offlinedataservice.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.model.dto.MessageBody;
import com.shanyangcode.common.model.dto.MessageRequest;
import com.shanyangcode.common.model.vo.MessageResponse;
import io.minio.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import static com.shanyangcode.offlinedataservice.service.MessageAccess.check;

@Service
public class ForwardService {
    private final MessageAccess access;
    private final MessageJournal journal;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String prefix;
    private final MinioClient minio;

    public ForwardService(MessageAccess access, MessageJournal journal, JdbcTemplate jdbc, TransactionTemplate tx,
            @Value("${minio.url:${MINIO_URL:http://127.0.0.1:19000}}") String url,
            @Value("${minio.access-key:${MINIO_ACCESS_KEY:}}") String key,
            @Value("${minio.secret-key:${MINIO_SECRET_KEY:}}") String secret) {
        this.access=access;
        this.journal=journal;
        this.jdbc=jdbc;
        this.tx=tx;
        this.prefix=url.replaceAll("/+$","")+"/"+CommonConstant.BUCKET_NAME+"/";
        this.minio=key.isBlank()||secret.isBlank()?null:MinioClient.builder().endpoint(url).credentials(key,secret).build();
    }

    public record Forward(long sourceSessionId,long sourceMessageId,long targetSessionId,String clientMessageId) {}

    public MessageJournal.Receipt forward(long uid, Forward f) {
        check(f.clientMessageId!=null && f.clientMessageId.matches("[A-Za-z0-9_-]{1,90}"),"无效的转发编号");
        MessageResponse source=access.require(uid,f.sourceSessionId,f.sourceMessageId);
        check(source.getType()>=0 && source.getType()<=2,"该类型不能转发");
        int type=access.member(uid,f.targetSessionId);
        check(type==0 || type==1,"请转发到好友或群聊");
        var req=new MessageRequest();
        req.setProtocolVersion(2);
        req.setMessageId(IdWorker.getId());
        req.setReceiverId(access.checkSend(uid,f.targetSessionId,type));
        req.setSenderId(uid);
        req.setSessionId(f.targetSessionId);
        req.setSessionType(type);
        req.setType(source.getType());
        req.setClientMessageId(f.clientMessageId);
        req.setForwardSourceId(f.sourceMessageId);
        MessageBody body=new MessageBody();
        body.setContent(source.getBody().getContent());
        body.setCaption(source.getBody().getCaption());
        req.setBody(body);
        if (source.getType()==1) body.setContent(copyImage(uid,f,body.getContent()));
        try {
            return tx.execute(status -> {
                check(!jdbc.queryForList("""
                        SELECT message_id FROM message WHERE session_id=? AND message_id=?
                        AND recalled_at IS NULL FOR SHARE
                        """,Long.class,f.sourceSessionId,f.sourceMessageId).isEmpty(),"原消息已撤回");
                access.member(uid,f.sourceSessionId);
                return journal.store(req);
            });
        } catch (BusinessException rejected) {
            if (source.getType()==1) removeUnbound(body.getContent());
            throw rejected;
        }
    }

    private String copyImage(long uid,Forward f,String ref) {
        check(minio!=null && ref!=null && ref.startsWith(prefix),"图片无法转发");
        String from=ref.substring(prefix.length());
        check(from.matches("chat_[0-9]+_[0-9]+_[^/\\\\\\p{Cntrl}]+"),"原图片已失效");
        String target="chat_"+uid+"_"+f.sourceMessageId+"_forward_"+
                DigestUtil.sha256Hex(f.targetSessionId+":"+f.clientMessageId).substring(0,32);
        try {
            minio.copyObject(CopyObjectArgs.builder().bucket(CommonConstant.BUCKET_NAME).object(target)
                    .source(CopySource.builder().bucket(CommonConstant.BUCKET_NAME).object(from).build()).build());
            return prefix+target;
        } catch(Exception e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR,"图片复制失败，请稍后重试");
        }
    }

    private void removeUnbound(String ref) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM message WHERE type=1 AND INSTR(content,?)>0)",
                Boolean.class,ref))) return;
        try {
            minio.removeObject(RemoveObjectArgs.builder().bucket(CommonConstant.BUCKET_NAME).object(ref.substring(prefix.length())).build());
        } catch(Exception ignored) {
            // A failed cleanup must not mask the original business error.
        }
    }
}
