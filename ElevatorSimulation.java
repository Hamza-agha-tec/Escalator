import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// ==================== CLASSE PERSONNE ====================
class Personne implements Runnable {
    private static final AtomicInteger counter = new AtomicInteger(0);
    private final int id;
    private final int etageDepart;
    private final int etageDestination;
    private final Color couleur;
    private volatile String etat; // "attente", "cabine", "arrive"

    private static final Color[] COULEURS = {
            Color.RED, Color.BLUE, Color.GREEN, Color.ORANGE, Color.MAGENTA,
            Color.CYAN, new Color(139, 69, 19), new Color(255, 20, 147)
    };

    public Personne(int etageDepart, int etageDestination) {
        this.id = counter.incrementAndGet();
        this.etageDepart = etageDepart;
        this.etageDestination = etageDestination;
        this.couleur = COULEURS[id % COULEURS.length];
        this.etat = "attente";
    }

    @Override
    public void run() {
        // Le thread de la personne signale son existence — logique gérée par l'Immeuble
    }

    public int getId() { return id; }
    public int getEtageDepart() { return etageDepart; }
    public int getEtageDestination() { return etageDestination; }
    public Color getCouleur() { return couleur; }
    public String getEtat() { return etat; }
    public void setEtat(String etat) { this.etat = etat; }

    public boolean vaEnHaut() {
        return etageDestination > etageDepart;
    }

    @Override
    public String toString() {
        return "P" + id + "(" + etageDepart + "->" + etageDestination + ")";
    }
}

// ==================== CLASSE ETAGE ====================
class Etage {
    private final int numero;
    private final Queue<Personne> fileAttenteMontee;  // veut monter
    private final Queue<Personne> fileAttentDescente; // veut descendre

    public Etage(int numero) {
        this.numero = numero;
        this.fileAttenteMontee = new LinkedList<>();
        this.fileAttentDescente = new LinkedList<>();
    }

    public int getNumero() { return numero; }

    public synchronized void ajouterPersonne(Personne p) {
        if (p.getEtageDestination() > numero) {
            fileAttenteMontee.add(p);
        } else {
            fileAttentDescente.add(p);
        }
        notifyAll();
    }

    public synchronized Queue<Personne> getFileMontee() { return fileAttenteMontee; }
    public synchronized Queue<Personne> getFileDescente() { return fileAttentDescente; }

    public synchronized boolean aDesPersonnesEnAttente() {
        return !fileAttenteMontee.isEmpty() || !fileAttentDescente.isEmpty();
    }

    public synchronized boolean aDesPersonnesPourDirection(boolean montee) {
        return montee ? !fileAttenteMontee.isEmpty() : !fileAttentDescente.isEmpty();
    }

    public synchronized List<Personne> getPersonnesEnAttente() {
        List<Personne> liste = new ArrayList<>();
        liste.addAll(fileAttenteMontee);
        liste.addAll(fileAttentDescente);
        return liste;
    }
}

// ==================== CLASSE ASCENSEUR ====================
class Ascenseur implements Runnable {
    public static final int NB_ETAGES = 5;
    public static final int CAPACITE_MAX = 4;

    private volatile int etageActuel = 0;
    private volatile boolean montee = true;
    private final List<Personne> passagers;
    private final Semaphore semaphoreCapacite;
    private final Etage[] etages;
    private volatile boolean running = true;
    private final SimulationGUI gui;
    private final List<String> journal;

    public Ascenseur(Etage[] etages, SimulationGUI gui, List<String> journal) {
        this.etages = etages;
        this.gui = gui;
        this.journal = journal;
        this.passagers = new ArrayList<>();
        this.semaphoreCapacite = new Semaphore(CAPACITE_MAX, true);
    }

    @Override
    public void run() {
        while (running) {
            try {
                // Déposer les passagers arrivés à destination
                deposerPassagers();

                // Embarquer de nouveaux passagers
                embarquerPassagers();

                // Mettre à jour l'interface
                gui.repaint();

                Thread.sleep(800);

                // Décider de la prochaine action
                deplacerOuChangerDirection();

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private synchronized void deposerPassagers() {
        List<Personne> aDescendre = new ArrayList<>();
        for (Personne p : passagers) {
            if (p.getEtageDestination() == etageActuel) {
                aDescendre.add(p);
            }
        }
        for (Personne p : aDescendre) {
            passagers.remove(p);
            p.setEtat("arrive");
            semaphoreCapacite.release();
            log("✅ " + p + " est descendu à l'étage " + etageActuel);
        }
    }

    private synchronized void embarquerPassagers() throws InterruptedException {
        Etage etage = etages[etageActuel];
        Queue<Personne> file = montee
                ? etage.getFileMontee()
                : etage.getFileDescente();

        List<Personne> aEmbarquer = new ArrayList<>();
        synchronized (etage) {
            Iterator<Personne> it = file.iterator();
            while (it.hasNext() && passagers.size() + aEmbarquer.size() < CAPACITE_MAX) {
                Personne p = it.next();
                if (semaphoreCapacite.tryAcquire()) {
                    aEmbarquer.add(p);
                    it.remove();
                } else {
                    break;
                }
            }
        }

        for (Personne p : aEmbarquer) {
            passagers.add(p);
            p.setEtat("cabine");
            log("🚪 " + p + " embarque à l'étage " + etageActuel + " (direction " + (montee ? "↑" : "↓") + ")");
        }
    }

    private void deplacerOuChangerDirection() throws InterruptedException {
        // Vérifier s'il faut changer de direction
        boolean doitChangerDirection = false;

        if (montee && etageActuel == NB_ETAGES - 1) {
            doitChangerDirection = true;
        } else if (!montee && etageActuel == 0) {
            doitChangerDirection = true;
        }

        // Si aucun passager et direction actuelle sans demande, chercher optimal
        if (!doitChangerDirection) {
            synchronized (this) {
                if (passagers.isEmpty()) {
                    boolean demandeDirectionActuelle = false;
                    // Chercher s'il y a des demandes dans la direction actuelle
                    if (montee) {
                        for (int i = etageActuel; i < NB_ETAGES; i++) {
                            if (etages[i].aDesPersonnesPourDirection(true) ||
                                    (i > etageActuel && etages[i].aDesPersonnesPourDirection(false))) {
                                demandeDirectionActuelle = true;
                                break;
                            }
                        }
                    } else {
                        for (int i = etageActuel; i >= 0; i--) {
                            if (etages[i].aDesPersonnesPourDirection(false) ||
                                    (i < etageActuel && etages[i].aDesPersonnesPourDirection(true))) {
                                demandeDirectionActuelle = true;
                                break;
                            }
                        }
                    }
                    if (!demandeDirectionActuelle) {
                        // Chercher toute demande
                        boolean auMoinsUneDemande = false;
                        for (Etage e : etages) {
                            if (e.aDesPersonnesEnAttente()) { auMoinsUneDemande = true; break; }
                        }
                        if (auMoinsUneDemande) doitChangerDirection = true;
                    }
                }
            }
        }

        if (doitChangerDirection) {
            synchronized (this) {
                montee = !montee;
                log("🔄 Changement de direction : " + (montee ? "↑ Montée" : "↓ Descente") + " à l'étage " + etageActuel);
            }
        } else {
            // Se déplacer
            synchronized (this) {
                etageActuel += montee ? 1 : -1;
                etageActuel = Math.max(0, Math.min(NB_ETAGES - 1, etageActuel));
            }
            log("🏢 Ascenseur à l'étage " + etageActuel + " " + (montee ? "↑" : "↓"));
        }

        Thread.sleep(600);
    }

    private void log(String msg) {
        synchronized (journal) {
            journal.add(0, msg);
            if (journal.size() > 50) journal.remove(journal.size() - 1);
        }
        gui.repaint();
    }

    public synchronized int getEtageActuel() { return etageActuel; }
    public synchronized boolean isMontee() { return montee; }
    public synchronized List<Personne> getPassagers() { return new ArrayList<>(passagers); }
    public void stop() { running = false; }
}

// ==================== CLASSE IMMEUBLE ====================
class Immeuble {
    private final Etage[] etages;
    private final Ascenseur ascenseur;
    private final List<String> journal;
    private volatile boolean running = true;

    public Immeuble(SimulationGUI gui) {
        this.journal = Collections.synchronizedList(new ArrayList<>());
        this.etages = new Etage[Ascenseur.NB_ETAGES];
        for (int i = 0; i < Ascenseur.NB_ETAGES; i++) {
            etages[i] = new Etage(i);
        }
        this.ascenseur = new Ascenseur(etages, gui, journal);
    }

    public void demarrer() {
        // Thread de l'ascenseur
        Thread threadAscenseur = new Thread(ascenseur, "Thread-Ascenseur");
        threadAscenseur.setDaemon(true);
        threadAscenseur.start();

        // Thread générateur de personnes
        Thread generateur = new Thread(() -> {
            Random rand = new Random();
            while (running) {
                try {
                    Thread.sleep(rand.nextInt(2000) + 1000);
                    int depart = rand.nextInt(Ascenseur.NB_ETAGES);
                    int destination;
                    do {
                        destination = rand.nextInt(Ascenseur.NB_ETAGES);
                    } while (destination == depart);

                    Personne p = new Personne(depart, destination);
                    etages[depart].ajouterPersonne(p);

                    // Thread par personne (enrichissement)
                    Thread tp = new Thread(p, "Thread-Personne-" + p.getId());
                    tp.setDaemon(true);
                    tp.start();

                    synchronized (journal) {
                        journal.add(0, "👤 " + p + " attend à l'étage " + depart);
                        if (journal.size() > 50) journal.remove(journal.size() - 1);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }, "Thread-Generateur");
        generateur.setDaemon(true);
        generateur.start();
    }

    public void arreter() {
        running = false;
        ascenseur.stop();
    }

    public Etage[] getEtages() { return etages; }
    public Ascenseur getAscenseur() { return ascenseur; }
    public List<String> getJournal() { return journal; }
}

// ==================== CLASSE SIMULATIONGUI ====================
class SimulationGUI extends JFrame {
    private Immeuble immeuble;
    private JPanel panelImmeuble;
    private JTextArea journalArea;
    private JLabel lblInfo;
    private static final int LARGEUR_ETAGE = 420;
    private static final int HAUTEUR_ETAGE = 100;
    private static final int MARGE = 20;

    public SimulationGUI() {
        setTitle("🏢 Simulation Ascenseur Intelligent - Multithreading & Sémaphores");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLayout(new BorderLayout(10, 10));
        getContentPane().setBackground(new Color(30, 30, 40));

        immeuble = new Immeuble(this);
        construireInterface();
        pack();
        setLocationRelativeTo(null);
        setVisible(true);
        immeuble.demarrer();
    }

    private void construireInterface() {
        // Panel principal (immeuble)
        panelImmeuble = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                dessinerImmeuble((Graphics2D) g);
            }
        };
        panelImmeuble.setPreferredSize(new Dimension(LARGEUR_ETAGE + 200, Ascenseur.NB_ETAGES * HAUTEUR_ETAGE + 40));
        panelImmeuble.setBackground(new Color(245, 240, 225));
        add(panelImmeuble, BorderLayout.CENTER);

        // Panel droit : journal + info
        JPanel panelDroit = new JPanel(new BorderLayout(5, 5));
        panelDroit.setBackground(new Color(30, 30, 40));
        panelDroit.setPreferredSize(new Dimension(280, 0));

        lblInfo = new JLabel("<html><b>Ascenseur Intelligent</b><br/>Étage: 0 | Direction: ↑</html>", SwingConstants.CENTER);
        lblInfo.setForeground(Color.WHITE);
        lblInfo.setFont(new Font("Segoe UI", Font.BOLD, 13));
        lblInfo.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        panelDroit.add(lblInfo, BorderLayout.NORTH);

        journalArea = new JTextArea(20, 20);
        journalArea.setEditable(false);
        journalArea.setFont(new Font("Monospaced", Font.PLAIN, 11));
        journalArea.setBackground(new Color(20, 20, 30));
        journalArea.setForeground(new Color(180, 220, 180));
        JScrollPane scroll = new JScrollPane(journalArea);
        scroll.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(new Color(80, 120, 80)), "📋 Journal des événements",
                0, 0, new Font("Segoe UI", Font.BOLD, 11), Color.WHITE));
        panelDroit.add(scroll, BorderLayout.CENTER);

        // Boutons
        JPanel panelBoutons = new JPanel(new FlowLayout());
        panelBoutons.setBackground(new Color(30, 30, 40));
        JButton btnStop = new JButton("⏹ Arrêter");
        btnStop.addActionListener(e -> { immeuble.arreter(); btnStop.setEnabled(false); });
        btnStop.setBackground(new Color(180, 60, 60));
        btnStop.setForeground(Color.WHITE);
        btnStop.setFocusPainted(false);
        panelBoutons.add(btnStop);
        panelDroit.add(panelBoutons, BorderLayout.SOUTH);

        add(panelDroit, BorderLayout.EAST);

        // Titre
        JLabel titre = new JLabel("🏢 Simulation Ascenseur Intelligent", SwingConstants.CENTER);
        titre.setFont(new Font("Segoe UI", Font.BOLD, 16));
        titre.setForeground(Color.WHITE);
        titre.setOpaque(true);
        titre.setBackground(new Color(40, 80, 120));
        titre.setBorder(BorderFactory.createEmptyBorder(10, 0, 10, 0));
        add(titre, BorderLayout.NORTH);
    }

    private void dessinerImmeuble(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        Ascenseur asc = immeuble.getAscenseur();
        Etage[] etages = immeuble.getEtages();
        int etageAsc = asc.getEtageActuel();
        boolean montee = asc.isMontee();
        List<Personne> passagers = asc.getPassagers();

        int totalH = Ascenseur.NB_ETAGES * HAUTEUR_ETAGE;

        // Fond immeuble
        g.setColor(new Color(210, 200, 185));
        g.fillRect(0, 0, getWidth(), getHeight());

        // Colonne ascenseur (puits)
        int puitX = LARGEUR_ETAGE - 10;
        int puitW = 100;
        g.setColor(new Color(160, 155, 145));
        g.fillRect(puitX, MARGE, puitW, totalH);
        g.setColor(new Color(100, 95, 85));
        g.drawRect(puitX, MARGE, puitW, totalH);

        // Dessiner les étages (du bas vers le haut : étage 0 en bas)
        for (int i = 0; i < Ascenseur.NB_ETAGES; i++) {
            int y = MARGE + (Ascenseur.NB_ETAGES - 1 - i) * HAUTEUR_ETAGE;

            // Fond étage
            g.setColor(i % 2 == 0 ? new Color(230, 225, 210) : new Color(220, 215, 200));
            g.fillRect(0, y, LARGEUR_ETAGE - 10, HAUTEUR_ETAGE);
            g.setColor(new Color(150, 140, 120));
            g.drawLine(0, y, LARGEUR_ETAGE - 10, y);

            // Label étage
            g.setColor(new Color(60, 60, 60));
            g.setFont(new Font("Segoe UI", Font.BOLD, 14));
            g.drawString("Étage " + i, 8, y + 22);

            Etage etage = etages[i];
            List<Personne> fileMontee = new ArrayList<>(etage.getFileMontee());
            List<Personne> fileDescente = new ArrayList<>(etage.getFileDescente());

            // Indicateurs de direction
            if (!fileMontee.isEmpty()) {
                g.setColor(new Color(0, 160, 0));
                g.setFont(new Font("Segoe UI", Font.BOLD, 16));
                g.drawString("▲", 8, y + 50);
            }
            if (!fileDescente.isEmpty()) {
                g.setColor(new Color(200, 0, 0));
                g.setFont(new Font("Segoe UI", Font.BOLD, 16));
                g.drawString("▼", 8, y + 72);
            }

            // Personnes en attente montée
            int px = 45;
            for (int j = 0; j < Math.min(fileMontee.size(), 8); j++) {
                Personne p = fileMontee.get(j);
                dessinerPersonne(g, px + j * 28, y + 30, p, true);
            }
            // Personnes en attente descente
            px = 45;
            for (int j = 0; j < Math.min(fileDescente.size(), 8); j++) {
                Personne p = fileDescente.get(j);
                dessinerPersonne(g, px + j * 28, y + 60, p, false);
            }
        }

        // Cabine ascenseur
        int cabineY = MARGE + (Ascenseur.NB_ETAGES - 1 - etageAsc) * HAUTEUR_ETAGE;

        // Ombre
        g.setColor(new Color(0, 0, 0, 60));
        g.fillRoundRect(puitX + 6, cabineY + 6, puitW - 10, HAUTEUR_ETAGE - 8, 12, 12);

        // Corps cabine
        GradientPaint gp = new GradientPaint(puitX, cabineY, new Color(90, 130, 180),
                puitX + puitW, cabineY + HAUTEUR_ETAGE, new Color(50, 90, 140));
        g.setPaint(gp);
        g.fillRoundRect(puitX + 2, cabineY + 2, puitW - 12, HAUTEUR_ETAGE - 6, 10, 10);
        g.setColor(new Color(200, 220, 255));
        g.setStroke(new BasicStroke(2));
        g.drawRoundRect(puitX + 2, cabineY + 2, puitW - 12, HAUTEUR_ETAGE - 6, 10, 10);

        // Flèche direction
        g.setFont(new Font("Segoe UI", Font.BOLD, 22));
        g.setColor(montee ? new Color(100, 255, 100) : new Color(255, 100, 100));
        g.drawString(montee ? "▲" : "▼", puitX + 36, cabineY + 30);

        // Passagers dans la cabine
        int px = puitX + 4;
        for (int j = 0; j < Math.min(passagers.size(), 4); j++) {
            dessinerPersonne(g, px + j * 22, cabineY + 40, passagers.get(j), asc.isMontee());
        }

        // Compteur passagers
        g.setColor(Color.WHITE);
        g.setFont(new Font("Segoe UI", Font.BOLD, 11));
        g.drawString(passagers.size() + "/" + Ascenseur.CAPACITE_MAX, puitX + 28, cabineY + HAUTEUR_ETAGE - 8);

        // Numéro étage actuel
        g.setColor(new Color(255, 220, 80));
        g.setFont(new Font("Segoe UI", Font.BOLD, 12));
        g.drawString("Ét." + etageAsc, puitX + 24, cabineY + 18);

        // Mise à jour label info
        SwingUtilities.invokeLater(() -> {
            lblInfo.setText("<html><b>🏢 Ascenseur</b><br/>Étage: <b>" + etageAsc + "</b><br/>"
                    + "Direction: <b>" + (montee ? "↑ Montée" : "↓ Descente") + "</b><br/>"
                    + "Passagers: <b>" + passagers.size() + "/" + Ascenseur.CAPACITE_MAX + "</b></html>");
            List<String> j2 = immeuble.getJournal();
            synchronized (j2) {
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k < Math.min(j2.size(), 40); k++) {
                    sb.append(j2.get(k)).append("\n");
                }
                journalArea.setText(sb.toString());
            }
        });
    }

    private void dessinerPersonne(Graphics2D g, int x, int y, Personne p, boolean montee) {
        // Corps
        g.setColor(p.getCouleur());
        g.fillOval(x, y, 16, 16);
        g.setColor(p.getCouleur().darker());
        g.drawOval(x, y, 16, 16);

        // Numéro destination
        g.setColor(Color.WHITE);
        g.setFont(new Font("Segoe UI", Font.BOLD, 8));
        String dest = String.valueOf(p.getEtageDestination());
        g.drawString(dest, x + (dest.length() == 1 ? 5 : 2), y + 11);
    }

    @Override
    public void repaint() {
        if (panelImmeuble != null) panelImmeuble.repaint();
    }
}

// ==================== CLASSE PRINCIPALE ====================
public class ElevatorSimulation {
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {}
            new SimulationGUI();
        });
    }
}