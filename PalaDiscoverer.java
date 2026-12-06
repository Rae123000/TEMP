package fr.paladium.palaforge.common.discovery;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;

import org.apache.logging.log4j.Level;

import com.google.common.collect.Lists;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import cpw.mods.fml.common.FMLLog;
import cpw.mods.fml.common.MetadataCollection;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.ModContainerFactory;
import cpw.mods.fml.common.discovery.ASMDataTable;
import cpw.mods.fml.common.discovery.ITypeDiscoverer;
import cpw.mods.fml.common.discovery.ModCandidate;
import cpw.mods.fml.common.discovery.asm.ASMModParser;

/**
 * Discovers mods in Paladium .pala archives.
 * Unlike JarDiscoverer, this uses the explicit class list in mcmod.info.
 */
public class PalaDiscoverer implements ITypeDiscoverer
{
    @Override
    public List<ModContainer> discover(ModCandidate candidate, ASMDataTable table)
    {
        List<ModContainer> foundMods = Lists.newArrayList();
        JarFile jar = null;
        try
        {
            File source = candidate.getModContainer();
            FMLLog.fine("Examining file %s for potential mods", source.getName());
            jar = new JarFile(source);

            ZipEntry modInfoEntry = jar.getEntry("mcmod.info");
            if (modInfoEntry == null)
            {
                FMLLog.fine("The mod container %s appears to be missing an mcmod.info file", source.getName());
                return foundMods;
            }

            byte[] metadataBytes;
            try (InputStream input = jar.getInputStream(modInfoEntry);
                 ByteArrayOutputStream output = new ByteArrayOutputStream())
            {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1)
                {
                    output.write(buffer, 0, read);
                }
                metadataBytes = output.toByteArray();
            }

            MetadataCollection metadata = MetadataCollection.from(new ByteArrayInputStream(metadataBytes), source.getName());
            Collection<CustomModId> descriptors = new Gson().fromJson(
                    new String(metadataBytes, StandardCharsets.UTF_8),
                    new TypeToken<Collection<CustomModId>>() {}.getType());

            CustomModId descriptor = null;
            if (descriptors != null && descriptors.size() == 1)
            {
                CustomModId only = descriptors.iterator().next();
                if (only != null && only.classes != null && !only.classes.isEmpty())
                {
                    descriptor = only;
                }
            }

            if (descriptor == null)
            {
                FMLLog.info("The mod container %s appears to be an invalid PalaForge mod.", source.getName());
                metadata = MetadataCollection.from(null, "");
                return foundMods;
            }

            for (String classEntryName : descriptor.classes)
            {
                ZipEntry classEntry = jar.getEntry(classEntryName);
                if (classEntry == null)
                {
                    FMLLog.log(Level.WARN, "Unable to locate class %s in %s", classEntryName, source.getName());
                    continue;
                }

                ASMModParser parser;
                try
                {
                    parser = new ASMModParser(jar.getInputStream(classEntry));
                }
                catch (Exception exception)
                {
                    FMLLog.log(Level.ERROR, exception,
                            "There was a problem reading the entry %s in the pala %s - probably a corrupt zip",
                            classEntryName, source.getPath());
                    throw exception;
                }

                candidate.addClassEntry(classEntry.getName());
                parser.validate();
                parser.sendToTable(table, candidate);

                ModContainer container = ModContainerFactory.instance().build(parser, source, candidate);
                if (container != null)
                {
                    table.addContainer(container);
                    foundMods.add(container);
                    container.bindMetadata(metadata);
                }
            }
        }
        catch (Exception exception)
        {
            FMLLog.log(Level.WARN, exception, "Pala archive %s failed to read properly, it will be ignored",
                    candidate.getModContainer().getName());
        }
        finally
        {
            if (jar != null)
            {
                try
                {
                    jar.close();
                }
                catch (Exception ignored)
                {
                    // Best-effort close, matching Forge's archive discoverers.
                }
            }
        }
        return foundMods;
    }
}
