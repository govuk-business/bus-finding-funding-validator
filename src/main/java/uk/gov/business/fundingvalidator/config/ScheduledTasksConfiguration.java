package uk.gov.business.fundingvalidator.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Lets the validator run tasks by itself. The release step does not: it changes the database and stops. */
@Configuration
@EnableScheduling
@Profile("!release")
public class ScheduledTasksConfiguration {}
