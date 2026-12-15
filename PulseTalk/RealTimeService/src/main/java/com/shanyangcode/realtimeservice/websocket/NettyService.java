package com.shanyangcode.realtimeservice.websocket;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.NettyRuntime;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;


import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

@Configuration
@DependsOn("snowflakeDynamicUtil")
@RequiredArgsConstructor
public class NettyService {

    @Value("${netty.port:9101}")
    private int port;

    @Value("${minio.url:${MINIO_URL:http://127.0.0.1:19000}}")
    private String mediaEndpoint;

    private final NioEventLoopGroup bossGroup = new NioEventLoopGroup(1);


    private final NioEventLoopGroup workerGroup = new NioEventLoopGroup(NettyRuntime.availableProcessors() * 2);


    // Netty assigns a channel to one ordered executor. Blocking membership queries must
    // not stall the I/O loop handling heartbeats and writes for other connections.
    private final io.netty.util.concurrent.DefaultEventExecutorGroup business =
            new io.netty.util.concurrent.DefaultEventExecutorGroup(8,
                    new io.netty.util.concurrent.DefaultThreadFactory("message-worker"),
                    1024,io.netty.util.concurrent.RejectedExecutionHandlers.reject());
    private final StringRedisTemplate stringRedisTemplate;

    private final KafkaTemplate<String, String> kafkaTemplate;

    private final JdbcTemplate jdbcTemplate;

    @PostConstruct
    public void start() throws InterruptedException {
        run();
    }




    public void run() throws InterruptedException {
        ServerBootstrap serverBootstrap = new ServerBootstrap();
        serverBootstrap.group(bossGroup, workerGroup)
                .channel(NioServerSocketChannel.class)
                .childHandler(new ChannelInitializer<SocketChannel>() {

                    @Override
                    protected void initChannel(SocketChannel socketChannel) throws Exception {
                        ChannelPipeline channelPipeline = socketChannel.pipeline();
                        channelPipeline.addLast(new IdleStateHandler(90, 0, 0));
                        channelPipeline.addLast(new HttpServerCodec());
                        channelPipeline.addLast(new HttpObjectAggregator(65536));
                        channelPipeline.addLast(new WebSocketAuthHeader(stringRedisTemplate));
                        channelPipeline.addLast(new WebSocketServerProtocolHandler("/ws/netty", "pulsetalk", true));
                        channelPipeline.addLast(business,new WebSocketHandel(kafkaTemplate, stringRedisTemplate, jdbcTemplate, mediaEndpoint));
                    }
                });
        serverBootstrap.bind(port).sync();

    }


    @PreDestroy
    public void destroy() {
        bossGroup.shutdownGracefully();
        workerGroup.shutdownGracefully();
        business.shutdownGracefully();
    }

}
