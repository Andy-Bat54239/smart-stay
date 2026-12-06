package ga.lephilo.smartstay.access;

import java.io.Serializable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

@Entity
@Table(name = "role_permission")
@IdClass(RolePermission.Key.class)
public class RolePermission {

	public record Key(Role role, Module module) implements Serializable {
	}

	@Id
	@Enumerated(EnumType.STRING)
	private Role role;

	@Id
	@Enumerated(EnumType.STRING)
	private Module module;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Perm perm;

	protected RolePermission() {
	}

	public RolePermission(Role role, Module module, Perm perm) {
		this.role = role;
		this.module = module;
		this.perm = perm;
	}

	public Role getRole() {
		return role;
	}

	public Module getModule() {
		return module;
	}

	public Perm getPerm() {
		return perm;
	}

	public void setPerm(Perm perm) {
		this.perm = perm;
	}
}
