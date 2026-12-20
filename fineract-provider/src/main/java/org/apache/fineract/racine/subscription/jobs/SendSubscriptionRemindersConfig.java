/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.racine.subscription.jobs;

import org.apache.fineract.infrastructure.jobs.service.JobName;
import org.apache.fineract.racine.subscription.service.SubscriptionReminderService;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.launch.support.RunIdIncrementer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The "Send Subscription Reminders" job (SUB_RMD): daily at 08:00, the renewal reminder due today and any unsent
 * confirmations.
 */
@Configuration
public class SendSubscriptionRemindersConfig {

    @Autowired
    private JobRepository jobRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private SubscriptionReminderService reminderService;

    @Bean
    protected Step sendSubscriptionRemindersStep() {
        return new StepBuilder(JobName.SEND_SUBSCRIPTION_REMINDERS.name(), jobRepository)
                .tasklet(sendSubscriptionRemindersTasklet(), transactionManager).build();
    }

    @Bean
    public Job sendSubscriptionRemindersJob() {
        return new JobBuilder(JobName.SEND_SUBSCRIPTION_REMINDERS.name(), jobRepository).start(sendSubscriptionRemindersStep())
                .incrementer(new RunIdIncrementer()).build();
    }

    @Bean
    public SendSubscriptionRemindersTasklet sendSubscriptionRemindersTasklet() {
        return new SendSubscriptionRemindersTasklet(reminderService);
    }
}
