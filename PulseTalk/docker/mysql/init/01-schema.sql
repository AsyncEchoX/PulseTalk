SET NAMES utf8mb4;
CREATE DATABASE IF NOT EXISTS `PulseTalk` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE `PulseTalk`;

-- 1. 用户表
CREATE TABLE IF NOT EXISTS `user` (
    `user_id` BIGINT NOT NULL COMMENT '用户ID',
    `phone` VARCHAR(32) NULL COMMENT '用户手机号',
    `email` VARCHAR(128) NULL COMMENT '用户邮箱',
    `password` VARCHAR(128) NULL COMMENT '用户密码',
    `nickname` VARCHAR(64) NULL COMMENT '用户昵称',
    `avatar` VARCHAR(512) NULL COMMENT '用户头像URL',
    `gender` TINYINT DEFAULT 2 COMMENT '性别 0 女 1 男 2 未知',
    `description` VARCHAR(255) NULL COMMENT '个性签名',
    `state` TINYINT DEFAULT 0 COMMENT '状态 0 正常 1 封禁 2 注销',
    `role` TINYINT DEFAULT 0 COMMENT '角色类型 0 普通用户 1 管理员 2 超级管理员',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `is_delete` TINYINT NOT NULL DEFAULT 0 COMMENT '删除标记（0未删 1已删）',
    PRIMARY KEY (`user_id`),
    UNIQUE KEY `uk_email` (`email`),
    KEY `idx_phone` (`phone`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户表';

-- 2. 好友关系表（复合主键 user_id + friend_id）
CREATE TABLE IF NOT EXISTS `friend` (
    `user_id` BIGINT NOT NULL COMMENT '用户ID',
    `friend_id` BIGINT NOT NULL COMMENT '好友ID',
    `status` TINYINT NOT NULL DEFAULT 0 COMMENT '好友状态 0 好友 1 拉黑 2 删除',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`user_id`, `friend_id`),
    KEY `idx_friend_status` (`user_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='好友关系表';

-- 3. 好友申请表
CREATE TABLE IF NOT EXISTS `apply_friend` (
    `apply_friend_id` BIGINT NOT NULL COMMENT '好友申请ID',
    `sender_id` BIGINT NOT NULL COMMENT '发送者用户ID',
    `receiver_id` BIGINT NOT NULL COMMENT '接收者用户ID',
    `message` VARCHAR(255) DEFAULT '请求添加好友' COMMENT '申请附加消息',
    `status` TINYINT NOT NULL DEFAULT 0 COMMENT '申请状态 0 未读 1 通过 2 拒绝 3 已读 4 过期',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`apply_friend_id`),
    KEY `idx_sender_receiver` (`sender_id`, `receiver_id`),
    KEY `idx_receiver_status` (`receiver_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='好友申请表';

-- 4. 会话表
CREATE TABLE IF NOT EXISTS `session` (
    `session_id` BIGINT NOT NULL COMMENT '会话ID',
    `name` VARCHAR(128) NULL COMMENT '名称',
    `type` TINYINT NOT NULL COMMENT '类别：0 单聊，1 群聊，2 AI',
    `status` TINYINT NOT NULL DEFAULT 0 COMMENT '状态：0 正常，1 删除',
    `avatar` VARCHAR(512) NULL COMMENT '会话头像',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`session_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='会话表';

-- 5. 用户会话关系表
CREATE TABLE IF NOT EXISTS `user_session` (
    `user_id` BIGINT NOT NULL COMMENT '用户ID',
    `session_id` BIGINT NOT NULL COMMENT '会话ID',
    `role` TINYINT NOT NULL DEFAULT 2 COMMENT '角色：0 群主，1 管理员，2 普通用户',
    `status` TINYINT NOT NULL DEFAULT 0 COMMENT '状态：0 正常，1 删除',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`user_id`, `session_id`),
    KEY `idx_session_id` (`session_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户会话关系表';

-- 6. 消息表（注意：CanalClient 监听小写库表名 pulsetalk.message）
CREATE TABLE IF NOT EXISTS `message` (
    `message_id` BIGINT NOT NULL COMMENT '消息ID',
    `sender_id` BIGINT NOT NULL COMMENT '发送者ID',
    `session_id` BIGINT NOT NULL COMMENT '会话ID',
    `type` TINYINT NOT NULL DEFAULT 0 COMMENT '消息类型: 0 文本消息，1 图片消息，2 表情包，3 红包',
    `content` TEXT NULL COMMENT '消息内容',
    `reply_id` BIGINT NULL COMMENT '消息引用ID',
    `session_type` TINYINT NOT NULL DEFAULT 0 COMMENT '会话类型: 0 单聊，1 群聊，2 AI',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`message_id`),
    KEY `idx_session_time` (`session_id`, `created_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='消息表';

-- 7. 用户余额表
CREATE TABLE IF NOT EXISTS `user_balance` (
    `user_id` BIGINT NOT NULL COMMENT '用户ID',
    `balance` BIGINT NOT NULL DEFAULT 0 COMMENT '余额（单位：分）',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户余额表';

-- 8. 余额变动记录表
CREATE TABLE IF NOT EXISTS `balance_log` (
    `balance_log_id` BIGINT NOT NULL COMMENT '记录ID',
    `user_id` BIGINT NOT NULL COMMENT '用户ID',
    `amount` BIGINT NOT NULL COMMENT '变动金额（单位：分）',
    `type` TINYINT NOT NULL COMMENT '变动类型：0 发送红包，1 领取红包，2 红包退回',
    `related_id` BIGINT NULL COMMENT '关联ID（如红包ID）',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`balance_log_id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_related_id` (`related_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='余额变动记录表';

-- 9. 红包表
CREATE TABLE IF NOT EXISTS `red_packet` (
    `red_packet_id` BIGINT NOT NULL COMMENT '红包ID',
    `sender_id` BIGINT NOT NULL COMMENT '发送者用户ID',
    `session_id` BIGINT NOT NULL COMMENT '会话ID',
    `session_type` TINYINT NOT NULL COMMENT '会话类型：0 单聊，1 群聊',
    `red_packet_wrapper_text` VARCHAR(255) NULL COMMENT '红包封面文案',
    `red_packet_type` TINYINT NOT NULL COMMENT '红包类型：0 普通红包，1 拼手气红包',
    `total_amount` BIGINT NOT NULL COMMENT '红包总金额（单位：分）',
    `total_count` INT NOT NULL COMMENT '红包总个数',
    `status` TINYINT NOT NULL DEFAULT 0 COMMENT '状态：0 未领取完，1 已领取完，2 已过期',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`red_packet_id`),
    KEY `idx_session_id` (`session_id`),
    KEY `idx_sender_id` (`sender_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='红包表';

-- 10. 红包领取记录表
CREATE TABLE IF NOT EXISTS `red_packet_receive` (
    `red_packet_receive_id` BIGINT NOT NULL COMMENT '记录ID',
    `red_packet_id` BIGINT NOT NULL COMMENT '红包ID',
    `receiver_id` BIGINT NOT NULL COMMENT '领取者用户ID',
    `amount` BIGINT NOT NULL COMMENT '领取金额（单位：分）',
    `received_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '领取时间',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`red_packet_receive_id`),
    UNIQUE KEY `uk_packet_receiver` (`red_packet_id`, `receiver_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='红包领取记录表';

-- 预置 AI 助手用户（CommonConstant.AI_ID = 111111111）
INSERT IGNORE INTO `user` (`user_id`, `email`, `nickname`, `avatar`, `gender`, `description`, `state`, `role`, `is_delete`)
VALUES (111111111, 'ai@pulsetalk.local', '脉语AI助手', 'https://api.dicebear.com/7.x/bottts/svg?seed=PulseTalkAI', 2, 'PulseTalk 智能助手', 0, 1, 0);

-- 创建 Canal 专用复制账号（仅用于本地 binlog 同步）
CREATE USER IF NOT EXISTS 'canal'@'%' IDENTIFIED WITH mysql_native_password BY 'canal';
GRANT SELECT, REPLICATION SLAVE, REPLICATION CLIENT ON *.* TO 'canal'@'%';
FLUSH PRIVILEGES;
