package com.player.pay;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.http.client.HttpClientAutoConfiguration;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;

/**
 * 会员服务（pay）：会员套餐、用户会员情况、下单、支付（mock）、开通/续费。
 * 音乐、电影等业务共用同一套会员（user_vip / vip_order / vip_package）。
 */
@SpringBootApplication(
        scanBasePackages = "com.player.pay", exclude = {
            HttpClientAutoConfiguration.class,
            RestClientAutoConfiguration.class,
        }
)
@EnableDiscoveryClient
@MapperScan("com.player.pay.mapper")
public class PayApplication {

    public static void main(String[] args) {
        SpringApplication.run(PayApplication.class, args);
    }

}
