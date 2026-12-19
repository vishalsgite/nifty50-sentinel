package com.zerored.sentinel.basket;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name="sentinel.basket.enabled",havingValue="true")
@EnableScheduling
class BasketRetention {
    private final BasketStore store;
    BasketRetention(BasketStore store) {this.store=store;}

    @Scheduled(fixedDelay=30000)
    void purge() {store.purgeExpired();}
}
