package tn.mizan.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
@Table(name = "transactions")
public class Transaction {

    public enum Type { REVENU, DEPENSE }
    public enum Status { DECLAREE, JUSTIFIEE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "merchant_id")
    private Merchant merchant;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    // montant en millimes (1 TND = 1000 millimes), jamais de double
    @Column(nullable = false)
    private long amountMillimes;

    private String category;
    private String description;

    @Column(nullable = false)
    private LocalDate date;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.DECLAREE;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Merchant getMerchant() { return merchant; }
    public void setMerchant(Merchant merchant) { this.merchant = merchant; }
    public Type getType() { return type; }
    public void setType(Type type) { this.type = type; }
    public long getAmountMillimes() { return amountMillimes; }
    public void setAmountMillimes(long amountMillimes) { this.amountMillimes = amountMillimes; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
}