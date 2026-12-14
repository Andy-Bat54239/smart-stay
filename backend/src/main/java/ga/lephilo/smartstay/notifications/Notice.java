package ga.lephilo.smartstay.notifications;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "notice")
public class Notice {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false)
	private Instant at = Instant.now();
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private NoticeKind kind;
	@Column(nullable = false)
	private boolean high;
	@Column(nullable = false)
	private String en;
	@Column(nullable = false)
	private String fr;
	private String link;
	/** Role names (enum constants) the notice is for. */
	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(nullable = false)
	private List<String> roles = new ArrayList<>();
	private UUID userId;

	protected Notice() {
	}

	Notice(NoticeKind kind, boolean high, String en, String fr, String link, List<String> roles, UUID userId) {
		this.kind = kind;
		this.high = high;
		this.en = en;
		this.fr = fr;
		this.link = link;
		this.roles = new ArrayList<>(roles);
		this.userId = userId;
	}

	public UUID getId() { return id; }
	public Instant getAt() { return at; }
	public NoticeKind getKind() { return kind; }
	public boolean isHigh() { return high; }
	public String getEn() { return en; }
	public String getFr() { return fr; }
	public String getLink() { return link; }
	public List<String> getRoles() { return roles; }
	public UUID getUserId() { return userId; }
}
