package com.metatrace.server.entity;

import jakarta.persistence.*;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity
@Table(name = "roles")
public class Role {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 32)
    private String code;

    @Column(nullable = false, length = 64)
    private String name;

    @Column(nullable = false, length = 255)
    private String description;

    @Column(name = "home_route", nullable = false, length = 64)
    private String homeRoute;

    @Column(name = "data_scope", nullable = false, length = 32)
    private String dataScope;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
        name = "role_permissions",
        joinColumns = @JoinColumn(name = "role_id"),
        inverseJoinColumns = @JoinColumn(name = "permission_id")
    )
    @OrderBy("id ASC")
    private Set<Permission> permissions = new LinkedHashSet<>();

    public Role() {}

    public Role(String code, String name, String description, String homeRoute, String dataScope) {
        this.code = code;
        this.name = name;
        this.description = description;
        this.homeRoute = homeRoute;
        this.dataScope = dataScope;
    }

    public Long getId() { return id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getHomeRoute() { return homeRoute; }
    public void setHomeRoute(String homeRoute) { this.homeRoute = homeRoute; }
    public String getDataScope() { return dataScope; }
    public void setDataScope(String dataScope) { this.dataScope = dataScope; }
    public Set<Permission> getPermissions() { return permissions; }
    public void setPermissions(Set<Permission> permissions) { this.permissions = permissions; }
}
