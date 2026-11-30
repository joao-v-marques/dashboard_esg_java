package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import com.joao_v_marques.dashboard_esg.shared.storage.StoredFile;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_qualification.SupplierQualification;
import com.joao_v_marques.dashboard_esg.users.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.OffsetDateTime;

@Entity
@Table(name = "qualification_documents")
@Getter
@Setter
@NoArgsConstructor
public class QualificationDocument {

    // Identificação
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "qualification_id", nullable = false)
    private SupplierQualification qualification;

    // Infos do documento
    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "description", nullable = false)
    private String description;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "file_id", nullable = false, unique = true)
    private StoredFile file;

    @Column(name = "has_expiry", nullable = false)
    private boolean hasExpiry;

    @Column(name = "expiry_date")
    private LocalDate expiryDate;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "replaces_document_id")
    private QualificationDocument replacesDocument;

    @Column(name = "is_current", nullable = false)
    private boolean isCurrent = true;

    @Column(name = "is_conformity", nullable = false)
    private boolean isConformity;

    @Column(name = "notes")
    private String notes;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "inserted_by", nullable = false)
    private User insertedBy;

    @Column(name = "created_at")
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "updated_at")
    private OffsetDateTime updatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private User updatedBy;
}
