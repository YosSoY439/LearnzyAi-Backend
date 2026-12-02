package th.ac.mju.itsci.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import java.util.TimeZone;

@SpringBootApplication(scanBasePackages = "th.ac.mju.itsci")
@EntityScan(basePackages = "th.ac.mju.itsci.learnzy.entity")
@EnableJpaRepositories(basePackages = "th.ac.mju.itsci.learnzy.repository")
public class LearnZyApplication {

	static {
		// Align JVM LocalDateTime.now() with MySQL serverTimezone=UTC across local and cloud deployments.
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
	}

	public static void main(String[] args) {
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		SpringApplication.run(LearnZyApplication.class, args);
	}

}
