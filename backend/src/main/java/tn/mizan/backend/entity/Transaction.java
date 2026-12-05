package tn.mizan.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "transactions", indexes = @Index(name = "idx_tx_business_date", columnList = "business_id, transaction_date"))
public class Transaction {
    public enum Type { REVENUE, EXPENSE }
    public enum InputMethod { MANUAL, TEXT_AI, VOICE_AI, OCR }
    public enum Provenance { DECLAREE, JUSTIFIEE }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Integer id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "business_id", nullable = false) private Business business;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "recorded_by_user_id", foreignKey = @ForeignKey(name = "fk_tx_recorder")) private User recordedBy;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Type type;
    @Column(nullable = false, length = 30) private String category;
    @Column(name = "amount_millimes", nullable = false) private long amountMillimes;
    @Column(nullable = false, length = 3) private String currency = "TND";
    @Column(name = "transaction_date", nullable = false) private LocalDate transactionDate;
    @Column(columnDefinition = "TEXT") private String description;
    @Column(name = "raw_input", columnDefinition = "TEXT") private String rawInput;
    @Enumerated(EnumType.STRING) @Column(name = "input_method", nullable = false) private InputMethod inputMethod;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Provenance provenance = Provenance.DECLAREE;
    @Column(name = "validated_at", nullable = false) private LocalDateTime validatedAt;
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false) private LocalDateTime createdAt;
    @Column(name = "deleted_at") private LocalDateTime deletedAt;
    public Integer getId() { return id; }
    public Business getBusiness() { return business; }
    public void setBusiness(Business business) { this.business = business; }
    public User getRecordedBy() { return recordedBy; }
    public void setRecordedBy(User recordedBy) { this.recordedBy = recordedBy; }
    public Type getType() { return type; }
    public void setType(Type type) { this.type = type; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public long getAmountMillimes() { return amountMillimes; }
    public void setAmountMillimes(long amountMillimes) { this.amountMillimes = amountMillimes; }
    public String getCurrency() { return currency; }
    public LocalDate getTransactionDate() { return transactionDate; }
    public void setTransactionDate(LocalDate transactionDate) { this.transactionDate = transactionDate; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getRawInput() { return rawInput; }
    public void setRawInput(String rawInput) { this.rawInput = rawInput; }
    public InputMethod getInputMethod() { return inputMethod; }
    public void setInputMethod(InputMethod inputMethod) { this.inputMethod = inputMethod; }
    public Provenance getProvenance() { return provenance; }
    public void setProvenance(Provenance provenance) { this.provenance = provenance; }
    public LocalDateTime getValidatedAt() { return validatedAt; }
    public void setValidatedAt(LocalDateTime validatedAt) { this.validatedAt = validatedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }
}
