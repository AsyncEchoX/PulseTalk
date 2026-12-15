-- Run once on an upgraded local MySQL instance. Abort if the dedicated schema exists.
CREATE DATABASE pulsetalk_v2_check CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE pulsetalk_v2_check;
SET NAMES utf8mb4;

-- Copy empty table definitions only. No account, chat or media data is copied.
CREATE TABLE user LIKE PulseTalk.user;
CREATE TABLE user_balance LIKE PulseTalk.user_balance;
CREATE TABLE user_session LIKE PulseTalk.user_session;
CREATE TABLE friend LIKE PulseTalk.friend;
CREATE TABLE `session` LIKE PulseTalk.`session`;
CREATE TABLE message LIKE PulseTalk.message;
CREATE TABLE message_search LIKE PulseTalk.message_search;
CREATE TABLE message_event LIKE PulseTalk.message_event;
CREATE TABLE message_favorite LIKE PulseTalk.message_favorite;
CREATE TABLE ai_run LIKE PulseTalk.ai_run;

INSERT INTO `session`(session_id,name,type) VALUES(100,'隔离基准',1);
INSERT INTO message(message_id,sender_id,session_id,type,content,session_type,created_time)
WITH digits AS (
    SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
    UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9
), numbers AS (
    SELECT a.n + b.n*10 + c.n*100 + d.n*1000 + e.n*10000 AS n
    FROM digits a CROSS JOIN digits b CROSS JOIN digits c CROSS JOIN digits d CROSS JOIN digits e
)
SELECT n+100000,10,100,0,CONCAT(IF(MOD(n,100)=0,'评审','普通'),'消息 ',n),
       1,TIMESTAMPADD(SECOND,n DIV 7,'2026-01-01 00:00:00')
FROM numbers;

INSERT INTO message_search(message_id,session_id,created_time,type,search_text)
SELECT message_id,session_id,created_time,type,content FROM message WHERE session_id=100;
SELECT COUNT(*) AS documents FROM message_search WHERE session_id=100;
